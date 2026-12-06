package com.harsh.pdfhinditranslator

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.harsh.pdfhinditranslator.core.Prefs
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class App : Application() {
    lateinit var prefs: Prefs

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        prefs = Prefs(this)
        val ch = NotificationChannel("jobs", "Translation jobs", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }
}

val Context.app: App get() = applicationContext as App
