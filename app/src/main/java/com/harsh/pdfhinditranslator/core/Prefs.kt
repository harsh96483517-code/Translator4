package com.harsh.pdfhinditranslator.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

data class AppSettings(
    val theme: Int = 0, // 0 system, 1 light, 2 dark
    val haptics: Boolean = true,
    val fontSize: Int = 12,
    val pageSize: PageSizeOpt = PageSizeOpt.A4,
    val quality: Quality = Quality.BALANCED,
    val previewOcr: Boolean = true,
    val online: Boolean = false,
    val endpoint: String = "",
    val apiKey: String = "",
    val engine: Int = 0 // 0 = ML Kit, 1 = IndicTrans2
)

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val state = MutableStateFlow(load())

    private fun load() = AppSettings(
        sp.getInt("theme", 0), sp.getBoolean("haptics", true), sp.getInt("fs", 12),
        runCatching { PageSizeOpt.valueOf(sp.getString("ps", "A4")!!) }.getOrDefault(PageSizeOpt.A4),
        runCatching { Quality.valueOf(sp.getString("q", "BALANCED")!!) }.getOrDefault(Quality.BALANCED),
        sp.getBoolean("pv", true), sp.getBoolean("online", false),
        sp.getString("ep", "") ?: "", sp.getString("key", "") ?: "", sp.getInt("engine", 0)
    )

    fun update(f: (AppSettings) -> AppSettings) {
        val n = f(state.value)
        state.value = n
        sp.edit().putInt("theme", n.theme).putBoolean("haptics", n.haptics).putInt("fs", n.fontSize)
            .putString("ps", n.pageSize.name).putString("q", n.quality.name).putBoolean("pv", n.previewOcr)
            .putBoolean("online", n.online).putString("ep", n.endpoint).putString("key", n.apiKey).putInt("engine", n.engine).apply()
    }
}
