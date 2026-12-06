package com.harsh.pdfhinditranslator.translation_engine

import com.google.mlkit.common.model.DownloadConditions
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
    suspend fun prepare()
    suspend fun translate(text: String): String
    fun close()
}

/** Default: free, on-device ML Kit English→Hindi (model downloaded once, ~30 MB). */
class MlKitProvider : TranslationProvider {
    override val name = "ML Kit (on-device)"
    override val isOnline = false
    private val tr = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.ENGLISH)
            .setTargetLanguage(TranslateLanguage.HINDI)
            .build()
    )

    override suspend fun prepare() { tr.downloadModelIfNeeded(DownloadConditions.Builder().build()).await() }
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
