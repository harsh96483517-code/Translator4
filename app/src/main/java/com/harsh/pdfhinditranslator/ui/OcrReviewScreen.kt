package com.harsh.pdfhinditranslator.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.harsh.pdfhinditranslator.app
import com.harsh.pdfhinditranslator.core.*
import com.harsh.pdfhinditranslator.data.DocEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import java.io.File

private fun blocksToText(b: List<Block>): String = b.joinToString("\n\n") {
    when (it.type) {
        BlockType.HEADING -> "# ${it.text}"
        BlockType.LIST -> "${it.marker} ${it.text}"
        else -> it.text
    }
}

private fun textToBlocks(s: String): List<Block> =
    s.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }.map { t ->
        val flat = t.replace("\n", " ")
        val m = Patterns.LIST.matchEntire(flat)
        when {
            t.startsWith("# ") -> Block(BlockType.HEADING, t.removePrefix("# ").trim(), level = 2)
            m != null -> Block(BlockType.LIST, m.groupValues[2].trim(), marker = m.groupValues[1])
            else -> Block(BlockType.PARA, flat)
        }
    }

@Composable
fun OcrReviewScreen(vm: MainVm, nav: NavHostController, id: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val doc by produceState<DocEntity?>(null, id) { value = vm.dao.docOnce(id) }
    val texts = remember { mutableStateMapOf<Int, String>() }
    val original = remember { mutableMapOf<Int, String>() }
    val loaded by produceState(false, doc) {
        val d = doc
        if (d != null) {
            withContext(Dispatchers.IO) {
                val opts = TranslateOptions.fromJson(d.optionsJson.ifEmpty { "{}" })
                val pages = if (opts.allPages) (1..d.pageCount).toList() else runCatching { PageRange.parse(opts.rangeText, d.pageCount) }.getOrDefault(emptyList())
                val work = Dirs.work(ctx, id)
                for (p in pages) {
                    val f = File(work, "e$p.json")
                    if (!f.exists()) continue
                    val pd = runCatching { PageData.decode(f.readText()) }.getOrNull() ?: continue
                    if (pd.ocr) {
                        val t = blocksToText(pd.blocks)
                        texts[p] = t
                        original[p] = t
                    }
                }
            }
            value = true
        }
    }

    GlassBackground {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            ScreenTitle("Review OCR text", { nav.popBackStack("home", false) })
            Text(
                "Fix any OCR mistakes. Separate paragraphs with a blank line; start a line with “# ” for a heading.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
            if (!loaded) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(texts.keys.sorted()) { p ->
                        GlassCard(Modifier.fillMaxWidth()) {
                            Text("Page $p", fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(texts[p] ?: "", { texts[p] = it }, Modifier.fillMaxWidth(), minLines = 3)
                        }
                    }
                }
            }
            GradientButton("Continue to translation", Modifier.fillMaxWidth().padding(top = 8.dp), enabled = loaded, icon = Icons.Filled.Translate) {
                val d = doc ?: return@GradientButton
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val work = Dirs.work(ctx, id)
                        for ((p, t) in texts) {
                            if (t == original[p]) continue
                            val f = File(work, "e$p.json")
                            val old = PageData.decode(f.readText())
                            f.writeText(old.copy(blocks = textToBlocks(t)).encode())
                            File(work, "t$p.json").delete()
                        }
                    }
                    val opts = TranslateOptions.fromJson(d.optionsJson.ifEmpty { "{}" }).copy(skipReview = true)
                    vm.translate(id, opts)
                    nav.navigate("progress/$id") { popUpTo("home") }
                }
            }
        }
    }
}
