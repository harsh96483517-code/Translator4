package com.harsh.pdfhinditranslator.translation_engine

import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Pluggable translation backend. Add new engines by implementing this interface. */
interface TranslationProvider {
    val name: String
    val isOnline: Boolean
    /** True for engines trained on single sentences (e.g. IndicTrans2): the translator then feeds one short sentence at a time. */
    val sentenceLevel: Boolean get() = false
    suspend fun prepare()
    suspend fun translate(text: String): String
    fun close()
}

/** Default: free, on-device ML Kit English→Hindi. Model preparation goes through the shared [ModelRepository]. */
class MlKitProvider(private val repo: ModelRepository) : TranslationProvider {
    override val name = "ML Kit (on-device)"
    override val isOnline = false
    private val tr = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.HINDI)
            .build()
    )

    override suspend fun prepare() {
        when (val st = repo.ensureReady()) {
            ModelState.Ready -> Unit
            is ModelState.Failed -> throw ModelUnavailableException(st.error)
            ModelState.Cancelled -> throw ModelUnavailableException(
                ModelError(ModelErrorKind.UNKNOWN, "Model preparation was stopped. Open Settings to check or restart the model download.", "state=Cancelled", false)
            )
            else -> throw ModelUnavailableException(
                ModelError(ModelErrorKind.UNKNOWN, "The Hindi model is not ready yet.", "state=$st", false)
            )
        }
    }

    override suspend fun translate(text: String): String = tr.translate(text).await()
    override fun close() { try { tr.close() } catch (_: Exception) { } }
}

/** Optional online provider for a LibreTranslate-compatible server (user supplied https endpoint). */
class LibreProvider(private val endpoint: String, private val apiKey: String) : TranslationProvider {
    override val name = "Online (LibreTranslate-compatible)"
    override val isOnline = true

    override suspend fun prepare() {
        require(endpoint.startsWith("https://")) { "Online endpoint must start with https:// (set it in Settings)." }
    }

    override suspend fun translate(text: String): String = withContext(Dispatchers.IO) {
        val c = URL(endpoint.trimEnd('/') + "/translate").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("q", text).put("source", "en").put("target", "hi").put("format", "text")
            if (apiKey.isNotBlank()) body.put("api_key", apiKey)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val resp = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("Online provider error $code: ${resp.take(200)}")
            JSONObject(resp).getString("translatedText")
        } finally {
            c.disconnect()
        }
    }

    override fun close() {}
}
