package com.leonardo.bebird.proto

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Cliente EXPERIMENTAL do protocolo UseeEar (família libWifiCamera.so).
 *
 * Implementação própria a partir da documentação pública do protocolo em
 * rom1504/ear_camera_reverse_engineer (docs/protocol.md, licença MIT) —
 * testado lá com uma câmera que anuncia rede `UseeEar-*`. NUNCA testado
 * com o Bebird R3 (SSID `bebird-XXXX`): é uma alternativa, não uma certeza.
 *
 * Fatos do protocolo usado aqui:
 *  - Câmera em 192.168.1.1; controle UDP nas portas 10005 e 10006.
 *  - Requisições têm cabeçalho de 12 bytes, little-endian:
 *    magic 0xffeeffee, sequência, comando, marcador 1, tamanho do payload.
 *  - Sequência de início: comando 1 (device-info) e 2 (licença) na 10005,
 *    comando 4 (abrir vídeo, com a porta UDP local) na 10006, comando 20
 *    (porta extra de notificação) na 10006 quando a câmera anuncia a
 *    capacidade correspondente.
 *  - Datagramas de vídeo (tipos 1 e 6) carregam fragmentos JPEG:
 *    cabeçalho de 16 bytes (tipo 1) ou 28 (tipo 6); byte 2 = sequência do
 *    frame, byte 3 = flag de último fragmento, byte 4 = nº esperado de
 *    fragmentos. Frame completo quando a flag e a contagem concordam;
 *    exige SOI `ff d8` e EOI `ff d9` nos últimos 15 bytes.
 */
class UseeEarClient(
    private val host: String = "192.168.1.1",
    private val videoPort: Int = 50000,
) {
    data class Frame(val bitmap: Bitmap, val jpeg: ByteArray)

    var onFrame: ((Frame) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var videoSocket: DatagramSocket? = null
    private var job: Job? = null
    @Volatile private var running = false
    private var sequence = 1

    fun start(scope: CoroutineScope) {
        if (running) return
        running = true
        job = scope.launch(Dispatchers.IO) {
            try {
                val address = InetAddress.getByName(host)
                videoSocket = DatagramSocket(videoPort).apply { soTimeout = 2_000 }
                onStatus?.invoke("Conectando em $host (UseeEar)…")
                command(1, 10_005, address, ByteArray(0)) // device-info
                command(2, 10_005, address, ByteArray(0)) // licença / device block
                val portPayload = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
                    .putShort(videoPort.toShort()).array()
                command(4, 10_006, address, portPayload) // abrir vídeo
                onStatus?.invoke("Conectado — aguardando vídeo de $host…")
                receiveLoop()
            } catch (e: Exception) {
                if (running) onError?.invoke("Falha ao conectar em $host: ${e.message}")
            } finally {
                stopInternal()
            }
        }
    }

    fun stop() {
        running = false
        job?.cancel()
        stopInternal()
    }

    private fun stopInternal() {
        try { videoSocket?.close() } catch (_: Exception) { }
        videoSocket = null
    }

    private fun command(id: Int, port: Int, address: InetAddress, payload: ByteArray) {
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0xffeeffee.toInt())
            .putShort((sequence++ and 0xFFFF).toShort())
            .putShort(id.toShort())
            .putShort(1)
            .putShort(payload.size.toShort())
            .array()
        val packet = header + payload
        DatagramSocket().use { socket ->
            socket.soTimeout = 800
            socket.send(DatagramPacket(packet, packet.size, address, port))
            // Resposta é melhor esforço: o vídeo é o sinal de que funcionou.
            try {
                val buf = ByteArray(4096)
                socket.receive(DatagramPacket(buf, buf.size))
            } catch (_: Exception) { }
        }
    }

    private fun receiveLoop() {
        val socket = videoSocket ?: return
        val buf = ByteArray(4096)
        var currentFrameSeq = -1
        val fragments = ArrayList<ByteArray>()
        var expectedCount = -1
        var lastPacketAt = System.currentTimeMillis()
        while (running) {
            try {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val data = packet.data.copyOf(packet.length)
                if (data.size < 16) continue
                lastPacketAt = System.currentTimeMillis()
                val type = data[0].toInt() and 0xFF
                if (type != 1 && type != 6) continue
                val headerSize = if (type == 1) 16 else 28
                if (data.size <= headerSize) continue
                val frameSeq = data[2].toInt() and 0xFF
                val isLast = data[3].toInt() != 0
                val count = data[4].toInt() and 0xFF
                if (frameSeq != currentFrameSeq) {
                    currentFrameSeq = frameSeq
                    fragments.clear()
                    expectedCount = -1
                }
                fragments.add(data.copyOfRange(headerSize, data.size))
                if (isLast) expectedCount = count
                if (expectedCount > 0 && fragments.size >= expectedCount) {
                    emitFrame(fragments)
                    fragments.clear()
                    expectedCount = -1
                }
            } catch (_: java.net.SocketTimeoutException) {
                if (System.currentTimeMillis() - lastPacketAt > 10_000) {
                    onStatus?.invoke(
                        "Sem vídeo há 10 s. Este protocolo pode não ser o do R3 — " +
                            "tente o modo Bebird ou use o modo galeria."
                    )
                    lastPacketAt = System.currentTimeMillis()
                }
            } catch (e: Exception) {
                if (running) onError?.invoke("Erro no stream: ${e.message}")
                break
            }
        }
    }

    private fun emitFrame(fragments: List<ByteArray>) {
        var total = 0
        for (f in fragments) total += f.size
        val jpeg = ByteArray(total)
        var offset = 0
        for (f in fragments) {
            f.copyInto(jpeg, offset)
            offset += f.size
        }
        if (jpeg.size < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return
        val tail = jpeg.copyOfRange(maxOf(0, jpeg.size - 15), jpeg.size)
        var hasEoi = false
        for (i in 0 until tail.size - 1) {
            if (tail[i] == 0xFF.toByte() && tail[i + 1] == 0xD9.toByte()) hasEoi = true
        }
        if (!hasEoi) return
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return
        onFrame?.invoke(Frame(bitmap, jpeg))
    }
}
