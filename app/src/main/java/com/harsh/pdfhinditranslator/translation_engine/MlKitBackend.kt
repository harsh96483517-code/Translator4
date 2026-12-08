package com.harsh.pdfhinditranslator.translation_engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.mlkit.common.MlKitException
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/** Real ML Kit implementation. Models live in app-private storage, so no storage permission is needed. */
class MlKitBackend(private val ctx: Context) : ModelBackend {
    private val manager get() = RemoteModelManager.getInstance()
    private val model by lazy { TranslateRemoteModel.Builder(TranslateLanguage.HINDI).build() }

    // Used only to ask ML Kit to prepare the language pair. Deliberately never closed: closing it while a
    // download is pending (e.g. after our wait timed out) could interfere with ML Kit's own download.
    private val preparer by lazy {
        Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.HINDI).build()
        )
    }

    private suspend fun <T> wrap(block: suspend () -> T): T = try {
        block()
    } catch (e: MlKitException) {
        throw ModelBackendException(e.errorCode, e.message, e)
    }

    override suspend fun isDownloaded(): Boolean = wrap { manager.isModelDownloaded(model).await() }

    override suspend fun download() {
        wrap { preparer.downloadModelIfNeeded(DownloadConditions.Builder().build()).await() }
    }

    override fun isOnline(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun freeBytes(): Long = ctx.filesDir.usableSpace

    private fun psCode(): Int = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx)

    override fun playServices(): PlayServicesStatus =
        when (psCode()) {
            ConnectionResult.SUCCESS, ConnectionResult.SERVICE_UPDATING -> PlayServicesStatus.OK
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> PlayServicesStatus.OUTDATED
            else -> PlayServicesStatus.UNAVAILABLE
        }

    override fun playServicesDetail(): String {
        val c = psCode()
        return "code=$c ${GoogleApiAvailability.getInstance().getErrorString(c)}"
    }
}

class PrefsModelStore(ctx: Context) : ModelStore {
    private val sp = ctx.getSharedPreferences("model_state", Context.MODE_PRIVATE)
    override var pendingSince: Long
        get() = sp.getLong("pending", 0L)
        set(v) { sp.edit().putLong("pending", v).apply() }
}
