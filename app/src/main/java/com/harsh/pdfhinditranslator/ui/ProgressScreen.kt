package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController

private val STEPS = listOf(
    "IMPORT" to "PDF imported",
    "TEXT_EXTRACTION" to "Text extraction",
    "OCR" to "OCR processing",
    "TRANSLATION" to "Translation processing",
    "PDF_GENERATION" to "PDF generation",
    "SUMMARY" to "Summary generation",
    "DONE" to "Final document ready"
)

private fun stepIndex(stage: String): Int = when (stage) {
    "", "IMPORT" -> 0
    "TEXT_EXTRACTION" -> 1
    "OCR" -> 2
    "MODEL_DOWNLOAD", "TRANSLATION" -> 3
    "PDF_GENERATION" -> 4
    "SUMMARY" -> 5
    else -> 6
}

@Composable
fun ProgressScreen(vm: MainVm, nav: NavHostController, id: String) {
    val doc by vm.doc(id).collectAsStateWithLifecycle(initialValue = null)
    val d = doc
    LaunchedEffect(d?.status) {
        when (d?.status) {
            "DONE" -> nav.navigate("result/$id") { popUpTo("home") }
            "OCR_REVIEW" -> nav.navigate("ocr/$id") { popUpTo("home") }
        }
    }
    GlassBackground {
        if (d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@GlassBackground
        }
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ScreenTitle("Translating", { nav.popBackStack("home", false) })
            Text(d.name, maxLines = 1)
            GlassCard(Modifier.fillMaxWidth()) {
                Text("${d.percent}%", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = d.percent / 100f, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                when (d.status) {
                    "RUNNING" -> {
                        val label = if (d.stage == "MODEL_DOWNLOAD") "Preparing Hindi model (first run downloads it, this can take a while)…" else "Page ${d.curPage} of ${d.totalPages}"
                        Text(label)
                        Text("Estimated time left: ${fmtEta(d.etaSec)}", style = MaterialTheme.typography.bodySmall)
                    }
                    "QUEUED" -> Text("Waiting to start…")
                    "FAILED" -> Text(d.error ?: "Failed", color = Color(0xFFD33C3C))
                    "CANCELLED" -> Text("Cancelled. Progress is saved; you can resume.")
                    else -> Text(d.status)
                }
            }
            GlassCard(Modifier.fillMaxWidth()) {
                val cur = if (d.status == "DONE") 6 else stepIndex(d.stage)
                STEPS.forEachIndexed { i, (key, label) ->
                    if (key == "OCR" && d.kind == "TEXT") return@forEachIndexed
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (i < cur) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null,
                            tint = if (i < cur) Color(0xFF2E9E5B) else if (i == cur && d.status == "RUNNING") Purple else Color.Gray
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(label, fontWeight = if (i == cur && d.status == "RUNNING") FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            when (d.status) {
                "RUNNING", "QUEUED" -> OutlinedButton({ vm.cancel(d.id) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Cancel, null); Spacer(Modifier.width(8.dp)); Text("Cancel")
                }
                "FAILED", "CANCELLED" -> GradientButton(
                    if (d.status == "FAILED") "Retry" else "Resume", Modifier.fillMaxWidth(), icon = Icons.Filled.Replay
                ) { vm.retry(d) }
            }
        }
    }
}
