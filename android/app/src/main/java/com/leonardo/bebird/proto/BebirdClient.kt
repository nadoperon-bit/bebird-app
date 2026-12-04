package com.leonardo.bebird.proto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.TreeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cliente EXPERIMENTAL do protocolo Bebird (Wi-Fi).
 *
 * Implementação própria a partir da documentação pública do protocolo em
 * aaronsb/bebird-viewer (docs/protocol.md) — testado lá com o modelo ES
 * (firmware 4.0.24.997). NUNCA testado com o R3: trate como experimental.
 *
 * Fatos do protocolo usado aqui:
 *  - Câmera em 192.168.5.1; vídeo UDP porta 58080, comandos porta 58090.
 *  - START do vídeo: bytes `20 36`; STOP: `20 37`, do mesmo socket/porta.
 *  - O vídeo para em ~1 s sem keepalive: o app oficial (e este cliente)
 *    consulta a bateria (`66 3A` na 58090) 1× por segundo.
 *  - Cada datagrama de vídeo carrega parte de um JPEG:
 *    byte 0 = id do frame, byte 1 = 0 (mais pacotes) ou != 0 (último),
 *    byte 2 = índice do pacote (a partir de 1), byte 3 = ângulo de rotação
 *    (no último pacote), bytes 4… = dados JPEG. Pacotes concatenados em
 *    ordem de índice; frame descartado se faltar algum índice.
 *  - Luz da ponta: `66 3C <nível 0-100>` e depois `66 3C FF` para confirmar.
 *  - Enviar STOP antes de START e STOP ao sair: o aparelho continua
 *    transmitindo para todo cliente que já mandou START até receber STOP.
 */
class BebirdClient(
    private val host: String = "192.168.5.1",
    private val videoPort: Int = 58080,
    private val commandPort: Int = 58090,
    private val clientPort: Int = 58081,
) {
    data class Frame(val bitmap: Bitmap, val jpeg: ByteArray, val rollDegrees: Int)

    var onFrame: ((Frame) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var videoSocket: DatagramSocket? = null
    private var commandSocket: DatagramSocket? = null
    private var job: Job? = null
    private var keepaliveJob: Job? = null
    @Volatile private var running = false

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            try {
                val address = InetAddress.getByName(host)
                videoSocket = DatagramSocket(clientPort).apply { soTimeout = 2_000 }
                commandSocket = DatagramSocket()
                // STOP antes de START: limpa uma sessão anterior presa no aparelho.
                sendVideo(byteArrayOf(0x20, 0x37), address)
                sendVideo(byteArrayOf(0x20, 0x36), address)
                onStatus?.invoke("Conectado — aguardando vídeo de $host…")
                keepaliveJob = scope.launch(Dispatchers.IO) {
                    while (isActive && running) {
                        try {
                            sendCommand(byteArrayOf(0x66, 0x3A), address)
                        } catch (_: Exception) { /* keepalive é melhor esforço */ }
                        delay(1_000)
                    }
                }
                receiveLoop(address)
            } catch (e: Exception) {
                if (running) onError?.invoke("Falha ao conectar em $host: ${e.message}")
            } finally {
                stopInternal()
            }
        }
    }

    /** Nível da luz da ponta (0–100). Só tem efeito após o commit `66 3C FF`. */
    fun setLight(level: Int) {
        try {
            val address = InetAddress.getByName(host)
            val clamped = level.coerceIn(0, 100)
            sendCommand(byteArrayOf(0x66, 0x3C, clamped.toByte()), address)
            sendCommand(byteArrayOf(0x66, 0x3C, 0xFF.toByte()), address)
        } catch (_: Exception) { /* sem luz, sem problema */ }
    }

    fun stop() {
        running = false
        job?.cancel()
        keepaliveJob?.cancel()
        stopInternal()
    }

    private fun stopInternal() {
        try {
            val address = InetAddress.getByName(host)
            videoSocket?.let { sendVideo(byteArrayOf(0x20, 0x37), address) }
        } catch (_: Exception) { }
        try { videoSocket?.close() } catch (_: Exception) { }
        try { commandSocket?.close() } catch (_: Exception) { }
        videoSocket = null
        commandSocket = null
    }

    private fun sendVideo(bytes: ByteArray, address: InetAddress) {
        val socket = videoSocket ?: return
        socket.send(DatagramPacket(bytes, bytes.size, address, videoPort))
    }

    private fun sendCommand(bytes: ByteArray, address: InetAddress) {
        val socket = commandSocket ?: return
        socket.send(DatagramPacket(bytes, bytes.size, address, commandPort))
    }

    /** Remonta JPEGs a partir dos datagramas de vídeo. */
    private fun receiveLoop(address: InetAddress) {
        val socket = videoSocket ?: return
        val buf = ByteArray(65_507)
        var currentFrameId = -1
        var parts = TreeMap<Int, ByteArray>()
        var roll = 0
        var lastPacketAt = System.currentTimeMillis()
        while (running) {
            try {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val data = packet.data.copyOf(packet.length)
                if (data.size < 5) continue
                lastPacketAt = System.currentTimeMillis()
                val frameId = data[0].toInt() and 0xFF
                val isLast = data[1].toInt() != 0
                val index = data[2].toInt() and 0xFF
                if (frameId != currentFrameId) {
                    currentFrameId = frameId
                    parts = TreeMap()
                    roll = 0
                }
                parts[index] = data.copyOfRange(4, data.size)
                if (isLast) {
                    roll = if (data[1].toInt() == 2) {
                        (data[3].toInt() and 0xFF) + 256
                    } else {
                        data[3].toInt() and 0xFF
                    }
                    emitFrame(parts, roll)
                    parts = TreeMap()
                }
            } catch (_: java.net.SocketTimeoutException) {
                if (System.currentTimeMillis() - lastPacketAt > 10_000) {
                    onStatus?.invoke(
                        "Sem vídeo há 10 s. O R3 pode usar outro protocolo — " +
                            "tente o modo UseeEar ou use o modo galeria."
                    )
                    lastPacketAt = System.currentTimeMillis()
                }
            } catch (e: Exception) {
                if (running) onError?.invoke("Erro no stream: ${e.message}")
                break
            }
        }
    }

    private fun emitFrame(parts: TreeMap<Int, ByteArray>, rollDegrees: Int) {
        if (parts.isEmpty()) return
        // Índices devem ser 1..N sem buracos; senão o frame é descartado.
        val maxIndex = parts.lastKey()
        if (parts.size != maxIndex) return
        var total = 0
        for (p in parts.values) total += p.size
        val jpeg = ByteArray(total)
        var offset = 0
        for (p in parts.values) {
            p.copyInto(jpeg, offset)
            offset += p.size
        }
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
        onFrame?.invoke(Frame(bitmap, jpeg, rollDegrees % 360))
    }
}
