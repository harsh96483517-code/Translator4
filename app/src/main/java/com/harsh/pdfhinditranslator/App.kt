package com.harsh.pdfhinditranslator

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.harsh.pdfhinditranslator.core.Prefs
import com.harsh.pdfhinditranslator.translation_engine.IndicModelManager
import com.harsh.pdfhinditranslator.translation_engine.MlKitBackend
import com.harsh.pdfhinditranslator.translation_engine.ModelRepository
import com.harsh.pdfhinditranslator.translation_engine.PrefsModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class App : Application() {
    lateinit var prefs: Prefs
    lateinit var models: ModelRepository
    lateinit var indic: IndicModelManager
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        prefs = Prefs(this)
        models = ModelRepository(
            MlKitBackend(this), PrefsModelStore(this), appScope,
            log = { m, t -> if (t != null) Log.w("ModelRepo", m, t) else Log.w("ModelRepo", m) }
        )
        indic = IndicModelManager(this, appScope)
        indic.refreshAsync()
        models.refreshAsync() // reconcile with RemoteModelManager after every process start
        val ch = NotificationChannel("jobs", "Translation jobs", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }
}

val Context.app: App get() = applicationContext as App
