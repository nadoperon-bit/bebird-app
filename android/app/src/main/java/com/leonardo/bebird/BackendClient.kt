package com.leonardo.bebird

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cliente do backend na Vercel (POST /api/interpret).
 * Envia a foto como multipart/form-data e devolve a interpretação em texto.
 */
object BackendClient {

    sealed interface Result {
        data class Ok(val interpretation: String, val warnings: List<String>) : Result
        data class Err(val message: String) : Result
    }

    suspend fun interpret(backendUrl: String, jpeg: ByteArray): Result =
        withContext(Dispatchers.IO) {
            try {
                val base = backendUrl.trim().trimEnd('/')
                if (base.isEmpty()) {
                    return@withContext Result.Err(
                        "Configure a URL do backend em \"Configurar backend\" " +
                            "(ex.: https://bebird-app.vercel.app)."
                    )
                }
                val boundary = "bebird-${System.currentTimeMillis()}"
                val url = URL("$base/api/interpret")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }
                val out = ByteArrayOutputStream().apply {
                    write("--$boundary\r\n".toByteArray())
                    write("Content-Disposition: form-data; name=\"image\"; filename=\"ouvido.jpg\"\r\n".toByteArray())
                    write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
                    write(jpeg)
                    write("\r\n--$boundary--\r\n".toByteArray())
                }
                conn.outputStream.use { it.write(out.toByteArray()) }
                val code = conn.responseCode
                val body = try {
                    (if (code in 200..299) conn.inputStream else conn.errorStream)
                        ?.readBytes()?.toString(Charsets.UTF_8).orEmpty()
                } catch (_: Exception) {
                    ""
                }
                if (code in 200..299) {
                    val text = extractString(body, "interpretation")
                        ?: return@withContext Result.Err("O backend respondeu, mas sem interpretação.")
                    val warnings = extractStringArray(body, "warnings")
                    Result.Ok(text, warnings)
                } else {
                    val err = extractString(body, "error")
                    Result.Err(
                        when (code) {
                        503 -> err ?: "Nenhuma chave gratuita configurada na Vercel. " +
                            "Crie uma chave gratuita (Groq primeiro) e configure-a no projeto."
                            else -> err ?: "O backend respondeu com erro HTTP $code."
                        }
                    )
                }
            } catch (e: Exception) {
                Result.Err("Não consegui falar com o backend: ${e.message ?: "erro de rede"}. " +
                    "Confira a URL e se o celular tem internet.")
            }
        }

    /** Extrai "chave": "valor" de um JSON simples, tratando escapes. */
    private fun extractString(json: String, key: String): String? {
        val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(json)?.groupValues?.getOrNull(1) ?: return null
        return raw
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\u00e7", "ç")
    }

    private fun extractStringArray(json: String, key: String): List<String> {
        val regex = Regex("\"$key\"\\s*:\\s*\\[([^]]*)]")
        val inner = regex.find(json)?.groupValues?.getOrNull(1) ?: return emptyList()
        return Regex("\"((?:\\\\.|[^\"\\\\])*)\"").findAll(inner).map {
            it.groupValues[1].replace("\\\"", "\"").replace("\\n", "\n")
        }.toList()
    }
}
