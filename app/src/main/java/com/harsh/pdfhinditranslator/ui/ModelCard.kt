package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Content of the "Hindi translation model" card: status, live MB progress bar, download button. */
@Composable
fun ModelCardContent(vm: MainVm) {
    val m by vm.model.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.checkModel() }
    Text("Hindi translation model", fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    when (m.phase) {
        "READY" -> Text("✓ Downloaded. Offline translation works without internet.", color = Color(0xFF2E9E5B))
        "DOWNLOADING" -> {
            if (m.total > 0) {
                val frac = (m.done.toFloat() / m.total).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = frac, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("${fmtSize(m.done)} / ${fmtSize(m.total)}  (${(frac * 100).toInt()}%)", fontWeight = FontWeight.Bold)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(if (m.done > 0) "Downloaded ${fmtSize(m.done)}…" else "Starting download… (needs internet)")
            }
            Text("Keep the app open until it finishes.", style = MaterialTheme.typography.bodySmall)
        }
        "FAILED" -> Text(m.message, color = Color(0xFFD33C3C))
        "CHECKING" -> Text("Checking…")
        else -> Text("Not downloaded yet. About 30 MB, one time only.")
    }
    if (m.phase != "READY" && m.phase != "DOWNLOADING" && m.phase != "CHECKING") {
        Spacer(Modifier.height(10.dp))
        GradientButton(if (m.phase == "FAILED") "Try again" else "Download Hindi model", Modifier.fillMaxWidth(), icon = Icons.Filled.FileDownload) {
            vm.downloadModel()
        }
    }
}
