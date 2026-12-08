package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.harsh.pdfhinditranslator.core.PageSizeOpt
import com.harsh.pdfhinditranslator.core.Quality

@Composable
fun SettingsScreen(vm: MainVm, nav: NavHostController) {
    val s by vm.prefs.state.collectAsStateWithLifecycle()
    var confirmOnline by remember { mutableStateOf(false) }
    GlassBackground {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            ScreenTitle("Settings", { nav.popBackStack() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("Appearance", fontWeight = FontWeight.SemiBold)
                    ChipRow(listOf(0, 1, 2), s.theme, { listOf("System", "Light", "Dark")[it] }) { v -> vm.prefs.update { it.copy(theme = v) } }
                    SwitchRow("Haptic feedback", s.haptics) { v -> vm.prefs.update { it.copy(haptics = v) } }
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("Defaults for new translations", fontWeight = FontWeight.SemiBold)
                    Text("Quality")
                    ChipRow(Quality.values().toList(), s.quality, { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { v -> vm.prefs.update { it.copy(quality = v) } }
                    Spacer(Modifier.height(6.dp))
                    Text("Page size (clean layout)")
                    ChipRow(PageSizeOpt.values().toList(), s.pageSize, { it.label }) { v -> vm.prefs.update { it.copy(pageSize = v) } }
                    Spacer(Modifier.height(6.dp))
                    Text("Font size: ${s.fontSize} pt")
                    Slider(s.fontSize.toFloat(), { v -> vm.prefs.update { it.copy(fontSize = v.toInt()) } }, valueRange = 9f..20f)
                    SwitchRow("Preview OCR text before translating", s.previewOcr) { v -> vm.prefs.update { it.copy(previewOcr = v) } }
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("Translation engine (offline)", fontWeight = FontWeight.SemiBold)
                    ChipRow(listOf(0, 1), s.engine, { if (it == 0) "ML Kit (Google)" else "IndicTrans2" }) { v -> vm.prefs.update { it.copy(engine = v) } }
                    Text(
                        if (s.engine == 0) "Fast. Needs the Hindi model from Google Play services (card below)."
                        else "Made for Indian languages. Slower. Needs the IndicTrans2 model (second card below).",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    ModelCardContent(vm)
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    IndicCardContent(vm)
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("Online translation (optional)", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Off by default. When on, PDF text is sent to the LibreTranslate-compatible server you enter below (https only). No account or paid key is required by the app itself.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    SwitchRow("Use online provider", s.online) { v -> if (v) confirmOnline = true else vm.prefs.update { it.copy(online = false) } }
                    OutlinedTextField(s.endpoint, { v -> vm.prefs.update { it.copy(endpoint = v.trim()) } }, Modifier.fillMaxWidth(), label = { Text("Server URL (https://…)") }, singleLine = true)
                    OutlinedTextField(s.apiKey, { v -> vm.prefs.update { it.copy(apiKey = v.trim()) } }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("API key (optional)") }, singleLine = true)
                    if (s.online) Text("Online mode is ON: text leaves your device.", color = Color(0xFFD33C3C), style = MaterialTheme.typography.bodySmall)
                }
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("Storage", fontWeight = FontWeight.SemiBold)
                    TextButton({ vm.clearTemp() }) { Text("Clear temporary files") }
                    Text("PDF Hindi Translator 1.0.0", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (confirmOnline) {
        AlertDialog(
            onDismissRequest = { confirmOnline = false },
            title = { Text("Send text online?") },
            text = { Text("With this on, the text of your PDFs is uploaded to the server you configured. Your PDF files themselves are not uploaded. Continue?") },
            confirmButton = { TextButton({ vm.prefs.update { it.copy(online = true) }; confirmOnline = false }) { Text("Yes, enable") } },
            dismissButton = { TextButton({ confirmOnline = false }) { Text("Cancel") } }
        )
    }
}
