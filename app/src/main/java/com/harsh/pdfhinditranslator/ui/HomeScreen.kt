package com.harsh.pdfhinditranslator.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.harsh.pdfhinditranslator.data.DocEntity
import com.harsh.pdfhinditranslator.translation_engine.IndicState
import com.harsh.pdfhinditranslator.translation_engine.ModelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(vm: MainVm, nav: NavHostController) {
    val docs by vm.docs.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val modelState by vm.modelState.collectAsStateWithLifecycle()
    val settings by vm.prefs.state.collectAsStateWithLifecycle()
    val indicState by vm.indicState.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importUris(uris)
    }
    val pickRead = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importUris(listOf(uri)) { nav.navigate("reader/${it.id}/original") }
    }
    val storage by produceState(0L to 0L, docs.size) { value = vm.storage() }

    GlassBackground {
        LazyColumn(
            Modifier.fillMaxSize().systemBarsPadding(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Purple, Blue))),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Filled.Translate, null, tint = Color.White) }
                    Spacer(Modifier.width(12.dp))
                    Text("PDF Hindi Translator", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton({ nav.navigate("settings") }) { Icon(Icons.Filled.Settings, "Settings") }
                }
            }
            item {
                GlassCard(Modifier.fillMaxWidth(), onClick = { pick.launch(arrayOf("application/pdf")) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.UploadFile, null, Modifier.size(44.dp), tint = Purple)
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text("Import PDF", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Pick one or more English PDFs (up to 500 pages)", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (importing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickAction("Open in reader", Icons.Filled.PictureAsPdf, Modifier.weight(1f)) { pickRead.launch(arrayOf("application/pdf")) }
                    QuickAction("Clear temp files", Icons.Filled.Delete, Modifier.weight(1f)) { vm.clearTemp() }
                    QuickAction("Settings", Icons.Filled.Settings, Modifier.weight(1f)) { nav.navigate("settings") }
                }
            }
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Storage, null)
                        Spacer(Modifier.width(10.dp))
                        Text("App files: ${fmtSize(storage.first)}   •   Free: ${fmtSize(storage.second)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (settings.engine == 0 && modelState !is ModelState.Ready && modelState !is ModelState.Checking) {
                item { GlassCard(Modifier.fillMaxWidth()) { ModelCardContent(vm) } }
            }
            if (settings.engine == 1 && indicState !is IndicState.Installed && indicState !is IndicState.Checking) {
                item { GlassCard(Modifier.fillMaxWidth()) { IndicCardContent(vm) } }
            }
            item { Text("Recent documents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            if (docs.isEmpty()) item { Text("No documents yet. Import a PDF to begin.", style = MaterialTheme.typography.bodyMedium) }
            items(docs, key = { it.id }) { d -> DocCard(d, vm, nav) }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Translation history", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (history.isNotEmpty()) TextButton({ vm.clearHistory() }) { Text("Clear") }
                }
            }
            if (history.isEmpty()) item { Text("Finished translations will appear here.", style = MaterialTheme.typography.bodyMedium) }
            items(history, key = { "h${it.id}" }) { h ->
                GlassCard(Modifier.fillMaxWidth(), onClick = { nav.navigate("result/${h.docId}") }) {
                    Text(h.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    val date = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(Date(h.finishedAt))
                    val extra = if (h.failedCount > 0) " • ${h.failedCount} page(s) failed" else ""
                    Text("$date • ${h.pagesDone}/${h.pagesTotal} pages$extra", style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun QuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    GlassCard(modifier, onClick = onClick) {
        Icon(icon, null, tint = Purple)
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2)
    }
}

@Composable
fun Thumb(path: String?, modifier: Modifier) {
    val bmp by produceState<Bitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) { BitmapFactory.decodeFile(path) }
    }
    val b = bmp
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color.Gray.copy(alpha = .2f)), contentAlignment = Alignment.Center) {
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Filled.PictureAsPdf, null)
    }
}

@Composable
private fun DocCard(d: DocEntity, vm: MainVm, nav: NavHostController) {
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val failedCount = if (d.failedPages.isBlank()) 0 else d.failedPages.split(",").size
    val busy = d.status == "RUNNING" || d.status == "QUEUED"

    fun open() {
        when (d.status) {
            "DONE" -> nav.navigate("result/${d.id}")
            "RUNNING", "QUEUED" -> nav.navigate("progress/${d.id}")
            "OCR_REVIEW" -> nav.navigate("ocr/${d.id}")
            else -> nav.navigate("reader/${d.id}/original")
        }
    }

    GlassCard(Modifier.fillMaxWidth(), onClick = { open() }) {
        Row {
            Thumb(d.thumbPath, Modifier.size(64.dp, 88.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                Text("${d.pageCount} pages • ${fmtSize(d.sizeBytes)} • English", style = MaterialTheme.typography.bodySmall)
                val kind = when (d.kind) { "SCANNED" -> "Scanned (OCR will be used)"; "MIXED" -> "Text + scanned pages"; else -> "Selectable text" }
                Text(kind, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                val (label, color) = when (d.status) {
                    "DONE" -> (if (failedCount > 0) "Translated • $failedCount page(s) failed" else "Translated") to Color(0xFF2E9E5B)
                    "RUNNING" -> "Translating ${d.percent}%" to Blue
                    "QUEUED" -> "Queued" to Blue
                    "OCR_REVIEW" -> "OCR review needed" to Color(0xFFE08A00)
                    "FAILED" -> "Failed" to Color(0xFFD33C3C)
                    "CANCELLED" -> "Cancelled (resumable)" to Color(0xFFE08A00)
                    else -> "Not translated" to Color.Gray
                }
                Text(
                    label, color = Color.White, fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Rename") }, { menu = false; rename = true })
                    DropdownMenuItem({ Text("Open original") }, { menu = false; nav.navigate("reader/${d.id}/original") })
                    if (d.translatedPath != null) {
                        DropdownMenuItem({ Text("Share Hindi PDF") }, { menu = false; vm.share(File(d.translatedPath)) })
                        DropdownMenuItem({ Text("Delete translation") }, { menu = false; vm.deleteTranslation(d) })
                    }
                    DropdownMenuItem({ Text("Remove document") }, { menu = false; confirmRemove = true })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        GradientButton(
            if (d.status == "DONE") "Translate again" else if (d.status == "CANCELLED" || d.status == "FAILED") "Resume / retry" else "Translate",
            Modifier.fillMaxWidth(), enabled = !busy, icon = Icons.Filled.Translate
        ) { nav.navigate("options/${d.id}") }
    }

    if (rename) {
        var t by remember { mutableStateOf(d.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.rename(d.id, t); rename = false }) { Text("Save") } },
            dismissButton = { TextButton({ rename = false }) { Text("Cancel") } }
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove document?") },
            text = { Text("This deletes the app's copy of the PDF and its translations. Your original file elsewhere on the phone is not touched.") },
            confirmButton = { TextButton({ vm.removeDoc(d); confirmRemove = false }) { Text("Remove") } },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } }
        )
    }
}
