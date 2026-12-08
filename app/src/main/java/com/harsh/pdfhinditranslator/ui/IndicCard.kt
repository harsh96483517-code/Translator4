package com.harsh.pdfhinditranslator.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.harsh.pdfhinditranslator.translation_engine.IndicState

/** Status/controls for the IndicTrans2 ONNX model. Progress here is real: the app downloads/copies the files itself. */
@Composable
fun IndicCardContent(vm: MainVm) {
    val st by vm.indicState.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.indicImport(uri)
    }
    Text("IndicTrans2 model (English → Hindi, offline)", fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    when (val s = st) {
        IndicState.Checking -> Text("Checking…", style = MaterialTheme.typography.bodySmall)
        IndicState.NotInstalled -> {
            Text("Not installed. Download it once from Hugging Face (needs internet), or import a folder you already downloaded. Afterwards it works without internet.")
            Spacer(Modifier.height(10.dp))
            GradientButton("Download model", Modifier.fillMaxWidth(), icon = Icons.Filled.FileDownload) { vm.indicDownload() }
            Spacer(Modifier.height(6.dp))
            OutlinedButton({ pick.launch(null) }, Modifier.fillMaxWidth()) { Text("Import from folder") }
        }
        is IndicState.Working -> {
            if (s.total > 0) {
                val frac = (s.done.toFloat() / s.total).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = frac, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text("${fmtSize(s.done)} / ${fmtSize(s.total)}  (${(frac * 100).toInt()}%)", fontWeight = FontWeight.Bold)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Text(s.label, style = MaterialTheme.typography.bodySmall)
            TextButton({ vm.indicCancel() }) { Text("Cancel") }
            Text("Cancel really stops the transfer. Partial files are kept so you can resume.", style = MaterialTheme.typography.bodySmall)
        }
        is IndicState.Installed -> {
            Text("✓ Installed (${fmtSize(s.bytes)}). Runs fully offline.", color = Color(0xFF2E9E5B))
            TextButton({ vm.indicDelete() }) { Text("Delete model") }
        }
        is IndicState.Failed -> {
            Text(s.message, color = Color(0xFFD33C3C))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.indicDownload() }) { Text("Try again") }
                OutlinedButton({ pick.launch(null) }) { Text("Import from folder") }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "Note: this engine is much slower than ML Kit (a few seconds per sentence on a phone). Best for short documents.",
        style = MaterialTheme.typography.bodySmall
    )
}
