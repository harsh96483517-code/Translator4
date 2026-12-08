package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.harsh.pdfhinditranslator.core.*
import com.harsh.pdfhinditranslator.data.DocEntity

@Composable
fun <T> ChipRow(items: List<T>, sel: T, label: (T) -> String, onSel: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { FilterChip(selected = it == sel, onClick = { onSel(it) }, label = { Text(label(it)) }) }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
fun OptionsScreen(vm: MainVm, nav: NavHostController, id: String) {
    val d by produceState<DocEntity?>(null, id) { value = vm.dao.docOnce(id) }
    val s by vm.prefs.state.collectAsStateWithLifecycle()
    val doc = d
    var o by remember(s) {
        mutableStateOf(TranslateOptions(quality = s.quality, pageSize = s.pageSize, fontSize = s.fontSize, previewOcr = s.previewOcr))
    }
    var err by remember { mutableStateOf<String?>(null) }

    GlassBackground {
        if (doc == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
                ScreenTitle("Translation settings", { nav.popBackStack() })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text(doc.name, fontWeight = FontWeight.SemiBold)
                        Text("English → Hindi • ${doc.pageCount} pages", style = MaterialTheme.typography.bodySmall)
                    }
                    if (s.online) {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Text("Online translation is ON", color = Color(0xFFD33C3C), fontWeight = FontWeight.Bold)
                            Text(
                                "The text of this PDF will be sent to your configured server (${s.endpoint.ifBlank { "no endpoint set" }}). Turn it off in Settings to stay fully offline.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (!s.online && s.engine == 1) {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Text("Engine: IndicTrans2 (offline)", fontWeight = FontWeight.Bold)
                            Text("Much slower than ML Kit (a few seconds per sentence). Best for short documents; change it in Settings.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text("Pages", fontWeight = FontWeight.SemiBold)
                        ChipRow(listOf(true, false), o.allPages, { if (it) "Full document" else "Selected / custom range" }) { o = o.copy(allPages = it) }
                        if (!o.allPages) {
                            OutlinedTextField(
                                o.rangeText, { o = o.copy(rangeText = it); err = null }, Modifier.fillMaxWidth().padding(top = 8.dp),
                                label = { Text("e.g. 1-5, 8, 10-12") }, supportingText = { Text("Document has ${doc.pageCount} pages") },
                                isError = err != null, singleLine = true
                            )
                            err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text("Translation quality", fontWeight = FontWeight.SemiBold)
                        ChipRow(Quality.values().toList(), o.quality, { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { o = o.copy(quality = it) }
                        Text(
                            when (o.quality) {
                                Quality.FAST -> "Large chunks: fastest, slightly less accurate."
                                Quality.BALANCED -> "Paragraph-sized chunks: good balance."
                                Quality.BEST -> "Sentence by sentence: most accurate, slowest."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        Text("Layout", fontWeight = FontWeight.SemiBold)
                        ChipRow(LayoutMode.values().toList(), o.layout, { if (it == LayoutMode.CLEAN) "Clean Hindi layout" else "Original page layout" }) { o = o.copy(layout = it) }
                        if (o.layout == LayoutMode.CLEAN) {
                            Spacer(Modifier.height(8.dp))
                            ChipRow(PageSizeOpt.values().toList(), o.pageSize, { it.label }) { o = o.copy(pageSize = it) }
                        } else {
                            Text("Each source page starts a new page with the original page size.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    GlassCard(Modifier.fillMaxWidth()) {
                        SwitchRow("Add Hindi summary on the last page", o.includeSummary) { o = o.copy(includeSummary = it) }
                        SwitchRow("Include original English text", o.includeEnglish) { o = o.copy(includeEnglish = it) }
                        if (doc.kind != "TEXT") SwitchRow("Preview OCR text before translating", o.previewOcr) { o = o.copy(previewOcr = it) }
                        Spacer(Modifier.height(6.dp))
                        Text("Font size: ${o.fontSize} pt")
                        Slider(o.fontSize.toFloat(), { o = o.copy(fontSize = it.toInt()) }, valueRange = 9f..20f)
                    }
                }
                GradientButton("Start translation", Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Filled.Translate) {
                    if (!o.allPages) {
                        try { PageRange.parse(o.rangeText, doc.pageCount) } catch (e: IllegalArgumentException) { err = e.message; return@GradientButton }
                    }
                    vm.translate(doc.id, o)
                    nav.navigate("progress/${doc.id}") { popUpTo("home") }
                }
            }
        }
    }
}
