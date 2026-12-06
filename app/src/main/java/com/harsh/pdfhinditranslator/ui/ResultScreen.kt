package com.harsh.pdfhinditranslator.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.harsh.pdfhinditranslator.pdf_reader.PdfPagesView
import com.harsh.pdfhinditranslator.pdf_reader.rememberReaderState
import java.io.File

@Composable
fun ResultScreen(vm: MainVm, nav: NavHostController, id: String) {
    val doc by vm.doc(id).collectAsStateWithLifecycle(initialValue = null)
    val d = doc
    var tab by remember { mutableIntStateOf(1) }
    var pending by remember { mutableStateOf<File?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pending
        if (uri != null && f != null) vm.exportTo(f, uri)
    }
    GlassBackground {
        if (d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@GlassBackground
        }
        val files = listOf(File(d.originalPath), d.translatedPath?.let { File(it) }, d.summaryPath?.let { File(it) })
        val current = files[tab]
        val failed = if (d.failedPages.isBlank()) emptyList() else d.failedPages.split(",")
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp)) {
            ScreenTitle("Result", { nav.popBackStack("home", false) })
            if (failed.isNotEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text("${failed.size} page(s) could not be translated: ${failed.joinToString(", ")}", color = Color(0xFFD33C3C), fontWeight = FontWeight.SemiBold)
                    Text("They appear in the PDF with a warning and the original English text. Nothing was skipped silently.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ vm.retry(d); nav.navigate("progress/${d.id}") { popUpTo("home") } }) { Text("Retry failed pages") }
                }
                Spacer(Modifier.height(6.dp))
            }
            d.error?.let {
                Text("Note: $it", color = Color(0xFFE08A00), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
            }
            TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                listOf("Original", "Hindi PDF", "Summary").forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (current != null && current.exists()) {
                    key(current.path) {
                        val rs = rememberReaderState(isDark())
                        PdfPagesView(current, rs, Modifier.fillMaxSize())
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Not available (summary was excluded or file deleted).") }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradientButton("Export", Modifier.weight(1f), enabled = current?.exists() == true, icon = Icons.Filled.FileDownload) {
                    pending = current
                    export.launch(current!!.name)
                }
                GradientButton("Share", Modifier.weight(1f), enabled = current?.exists() == true, icon = Icons.Filled.Share) { vm.share(current!!) }
                GradientButton("Reader", Modifier.weight(1f), enabled = current?.exists() == true, icon = Icons.Filled.PictureAsPdf) {
                    nav.navigate("reader/${d.id}/${listOf("original", "translated", "summary")[tab]}")
                }
            }
        }
    }
}
