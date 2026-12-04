package com.leonardo.bebird

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.leonardo.bebird.proto.BebirdClient
import com.leonardo.bebird.proto.UseeEarClient
import kotlinx.coroutines.launch

/**
 * Bebird App v1 — duas formas de capturar a foto do ouvido:
 *
 * 1) MODO GARANTIDO (aba "Foto"): a foto é tirada no app oficial Bebird e
 *    chega aqui pela galeria ou por Compartilhar. Funciona com qualquer
 *    modelo, inclusive o R3, sem depender de protocolo reverso.
 * 2) MODO EXPERIMENTAL (aba "Ao vivo"): viewer Wi-Fi direto no aparelho.
 *    Pode não funcionar no R3 — veja o README e o teste de 10 minutos.
 *
 * Em ambos os modos, a foto vai para o backend na Vercel (/api/interpret)
 * e a interpretação volta para a tela. Nada é enviado sem você tocar em
 * enviar (ou ligar o envio automático).
 */
class MainActivity : ComponentActivity() {

    private val sharedUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BebirdApp(sharedUri = sharedUri.value)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            @Suppress("DEPRECATION")
            val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (uri != null) sharedUri.value = uri
        }
    }
}

private fun readBytes(context: android.content.Context, uri: Uri): ByteArray? =
    try {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

private fun ByteArray.toBitmap(): Bitmap? =
    try {
        BitmapFactory.decodeByteArray(this, 0, size)
    } catch (_: Exception) {
        null
    }

@Composable
fun BebirdApp(sharedUri: Uri?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("bebird", android.content.Context.MODE_PRIVATE)
    }
    var tab by remember { mutableStateOf(0) } // 0 Foto, 1 Ao vivo, 2 Config
    var backendUrl by remember {
        mutableStateOf(prefs.getString("backend_url", "") ?: "")
    }
    var autoSend by remember { mutableStateOf(prefs.getBoolean("auto_send", true)) }

    // Estado da foto atual (qualquer origem) e da interpretação.
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var photoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf("") }
    var interpretation by remember { mutableStateOf("") }
    var warnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var sending by remember { mutableStateOf(false) }

    fun sendPhoto(bytes: ByteArray) {
        if (sending) return
        sending = true
        status = "Enviando foto para interpretar…"
        interpretation = ""
        scope.launch {
            when (val result = BackendClient.interpret(backendUrl, bytes)) {
                is BackendClient.Result.Ok -> {
                    interpretation = result.interpretation
                    warnings = result.warnings
                    status = "Interpretação pronta."
                }
                is BackendClient.Result.Err -> status = "Erro: ${result.message}"
            }
            sending = false
        }
    }

    fun loadPhoto(bytes: ByteArray) {
        photoBytes = bytes
        photoBitmap = bytes.toBitmap()
        status = "Foto carregada. Toque em \"Enviar foto para interpretar\"."
        if (autoSend) sendPhoto(bytes)
    }

    // Foto que chegou por Compartilhar (galeria / app oficial).
    LaunchedEffect(sharedUri) {
        if (sharedUri != null) {
            val bytes = readBytes(context, sharedUri)
            if (bytes != null) loadPhoto(bytes)
            else status = "Não consegui ler a foto compartilhada."
        }
    }

    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bytes = readBytes(context, uri)
            if (bytes != null) loadPhoto(bytes)
            else status = "Não consegui ler a foto escolhida."
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Top,
    ) {
        Text("Bebird App", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Foto do ouvido → interpretação automática (Muse Spark).",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { tab = 0 }) { Text("Foto") }
            OutlinedButton(onClick = { tab = 1 }) { Text("Ao vivo (experimental)") }
            OutlinedButton(onClick = { tab = 2 }) { Text("Config") }
        }
        Spacer(Modifier.height(16.dp))

        when (tab) {
            0 -> {
                Text(
                    "Modo garantido: tire a foto no app oficial Bebird e " +
                        "escolha ela aqui — ou compartilhe a foto da galeria " +
                        "para este app.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = {
                        pickPhoto.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }) { Text("Escolher foto da galeria") }
                    Text("Envio automático")
                    Switch(
                        checked = autoSend,
                        onCheckedChange = {
                            autoSend = it
                            prefs.edit().putBoolean("auto_send", it).apply()
                        },
                    )
                }
                Spacer(Modifier.height(12.dp))
                photoBitmap?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = "Foto do ouvido",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { photoBytes?.let { sendPhoto(it) } },
                    enabled = photoBytes != null && !sending,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Enviar foto para interpretar") }
            }

            1 -> LiveTab(
                onCapture = { bytes -> loadPhoto(bytes); tab = 0 },
            )

            2 -> {
                Text("URL base do backend na Vercel:", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = backendUrl,
                    onValueChange = { backendUrl = it },
                    placeholder = { Text("https://bebird-app.vercel.app") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    prefs.edit().putString("backend_url", backendUrl.trim()).apply()
                    status = "Backend salvo: ${backendUrl.trim()}"
                }) { Text("Salvar") }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Sem a MODEL_API_KEY configurada na Vercel, o backend " +
                        "responde 503 — isso é esperado até a chave ser criada. " +
                        "Veja o README do projeto.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium)
        if (interpretation.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text("Interpretação", style = MaterialTheme.typography.titleMedium)
            Text(interpretation, style = MaterialTheme.typography.bodyMedium)
        }
        warnings.forEach { warning ->
            Spacer(Modifier.height(8.dp))
            Text(warning, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Isto não é um diagnóstico médico. Se algo parecer fora do normal, " +
                "mostre a foto a um médico.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun LiveTab(onCapture: (ByteArray) -> Unit) {
    val scope = rememberCoroutineScope()
    var protocol by remember { mutableStateOf("Bebird") } // Bebird | UseeEar
    var ip by remember { mutableStateOf("192.168.5.1") }
    var connected by remember { mutableStateOf(false) }
    var liveStatus by remember { mutableStateOf("") }
    var frameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var frameBytes by remember { mutableStateOf<ByteArray?>(null) }
    var light by remember { mutableFloatStateOf(50f) }
    var activeBebird by remember { mutableStateOf<BebirdClient?>(null) }
    var activeUseeEar by remember { mutableStateOf<UseeEarClient?>(null) }

    val bebirdClient = remember {
        BebirdClient().apply {
            onFrame = { frame ->
                frameBitmap = frame.bitmap
                frameBytes = frame.jpeg
            }
            onStatus = { liveStatus = it }
            onError = { liveStatus = "Erro: $it" }
        }
    }
    val useeEarClient = remember {
        UseeEarClient().apply {
            onFrame = { frame ->
                frameBitmap = frame.bitmap
                frameBytes = frame.jpeg
            }
            onStatus = { liveStatus = it }
            onError = { liveStatus = "Erro: $it" }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "EXPERIMENTAL — viewer ao vivo direto no Bebird, sem o app oficial. " +
                "Nunca foi testado com o R3. Se a imagem não aparecer em ~10 s, " +
                "use a aba Foto.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Antes: ligue o Bebird e conecte o celular na rede dele (bebird-XXXX).",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { protocol = "Bebird"; ip = "192.168.5.1" }) {
                Text("Bebird (ES / R3?)")
            }
            OutlinedButton(onClick = { protocol = "UseeEar"; ip = "192.168.1.1" }) {
                Text("UseeEar")
            }
        }
        Text("Protocolo: $protocol", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = ip,
            onValueChange = { ip = it },
            label = { Text("IP da câmera") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                activeBebird?.stop()
                activeUseeEar?.stop()
                connected = true
                frameBitmap = null
                liveStatus = "Conectando…"
                if (protocol == "Bebird") {
                    BebirdClient(host = ip).apply {
                        onFrame = bebirdClient.onFrame
                        onStatus = bebirdClient.onStatus
                        onError = bebirdClient.onError
                        activeBebird = this
                        start(scope)
                    }
                } else {
                    UseeEarClient(host = ip).apply {
                        onFrame = useeEarClient.onFrame
                        onStatus = useeEarClient.onStatus
                        onError = useeEarClient.onError
                        activeUseeEar = this
                        start(scope)
                    }
                }
            }) { Text("Conectar") }
            OutlinedButton(onClick = {
                activeBebird?.stop()
                activeUseeEar?.stop()
                activeBebird = null
                activeUseeEar = null
                connected = false
                liveStatus = "Desconectado."
            }) { Text("Desconectar") }
        }
        if (protocol == "Bebird") {
            Text("Luz da ponta: ${light.toInt()}%")
            Slider(
                value = light,
                onValueChange = { light = it },
                onValueChangeFinished = { activeBebird?.setLight(light.toInt()) },
                valueRange = 0f..100f,
            )
        }
        if (liveStatus.isNotBlank()) Text(liveStatus)
        frameBitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = "Imagem ao vivo do Bebird",
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(
            onClick = { frameBytes?.let { onCapture(it) } },
            enabled = connected && frameBytes != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Capturar frame e interpretar") }
    }
}
