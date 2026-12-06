@file:OptIn(ExperimentalMaterial3Api::class)

package com.harsh.pdfhinditranslator.pdf_reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.harsh.pdfhinditranslator.data.BookmarkEntity
import com.harsh.pdfhinditranslator.data.DocEntity
import com.harsh.pdfhinditranslator.ui.GlassBackground
import com.harsh.pdfhinditranslator.ui.MainVm
import com.harsh.pdfhinditranslator.ui.isDark
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ReaderScreen(vm: MainVm, nav: NavHostController, id: String, which: String) {
    val doc by produceState<DocEntity?>(null, id) { value = vm.dao.docOnce(id) }
    val d = doc
    val path = when (which) {
        "translated" -> d?.translatedPath
        "summary" -> d?.summaryPath
        else -> d?.originalPath
    }
    val dark = isDark()
    val rs = rememberReaderState(dark)
    GlassBackground {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            if (d == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (path == null || !File(path).exists()) {
                Row(Modifier.padding(8.dp)) {
                    IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("This file is not available.") }
            } else {
                ReaderBody(vm, nav, d, File(path), which, rs)
            }
        }
    }
}

@Composable
private fun ColumnScope.ReaderBody(vm: MainVm, nav: NavHostController, d: DocEntity, file: File, which: String, rs: ReaderState) {
    val scope = rememberCoroutineScope()
    val bookmarks by vm.dao.bookmarks(file.path).collectAsStateWithLifecycle(emptyList())
    val first by remember { derivedStateOf { rs.listState.firstVisibleItemIndex } }
    var session by remember { mutableStateOf<PdfSession?>(null) }
    var count by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }
    var restored by remember { mutableStateOf(false) }

    LaunchedEffect(count) {
        if (count > 0 && !restored) {
            restored = true
            if (which == "original" && d.lastReadPage in 1 until count) rs.listState.scrollToItem(d.lastReadPage)
        }
    }
    LaunchedEffect(first) { if (which == "original" && restored) vm.dao.setLastRead(d.id, first) }

    val isMarked = bookmarks.any { it.page == first }

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        Text(d.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        IconButton({ sheet = true }) { Icon(Icons.Filled.Search, "Pages, bookmarks, search") }
        IconButton({
            scope.launch {
                if (isMarked) vm.dao.removeBookmark(file.path, first) else vm.dao.addBookmark(BookmarkEntity(path = file.path, page = first))
            }
        }) { Icon(if (isMarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, "Bookmark") }
        IconButton({ rs.dark = !rs.dark }) { Icon(if (rs.dark) Icons.Filled.LightMode else Icons.Filled.DarkMode, "Dark mode") }
    }
    LinearProgressIndicator(
        progress = if (count > 0) (first + 1f) / count else 0f,
        modifier = Modifier.fillMaxWidth()
    )
    PdfPagesView(
        file, rs, Modifier.weight(1f).fillMaxWidth().background(if (rs.dark) Color(0xFF111111) else Color(0x11000000)),
        onSession = { session = it; count = it?.pageCount ?: 0 }
    )
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton({ scope.launch { rs.listState.animateScrollToItem((first - 1).coerceAtLeast(0)) } }) { Icon(Icons.Filled.NavigateBefore, "Previous") }
        IconButton({ rs.zoom = (rs.zoom - .25f).coerceAtLeast(1f) }) { Icon(Icons.Filled.ZoomOut, "Zoom out") }
        TextButton({ jump = true }) { Text("${first + 1} / $count") }
        IconButton({ rs.zoom = (rs.zoom + .25f).coerceAtMost(4f) }) { Icon(Icons.Filled.ZoomIn, "Zoom in") }
        IconButton({ scope.launch { rs.listState.animateScrollToItem((first + 1).coerceAtMost((count - 1).coerceAtLeast(0))) } }) { Icon(Icons.Filled.NavigateNext, "Next") }
    }

    if (jump) {
        var t by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("Go to page (1–$count)") },
            text = {
                OutlinedTextField(t, { t = it.filter { c -> c.isDigit() } }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = {
                TextButton({
                    t.toIntOrNull()?.let { n -> if (n in 1..count) scope.launch { rs.listState.scrollToItem(n - 1) } }
                    jump = false
                }) { Text("Go") }
            },
            dismissButton = { TextButton({ jump = false }) { Text("Cancel") } }
        )
    }

    if (sheet) {
        ModalBottomSheet(onDismissRequest = { sheet = false }) {
            SheetContent(vm, file, session, count, bookmarks) { page ->
                sheet = false
                scope.launch { rs.listState.scrollToItem(page) }
            }
        }
    }
}

@Composable
private fun SheetContent(vm: MainVm, file: File, session: PdfSession?, count: Int, bookmarks: List<BookmarkEntity>, onGo: (Int) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Pair<Int, String>>?>(null) }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        TabRow(selectedTabIndex = tab) {
            listOf("Pages", "Bookmarks", "Search").forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) })
            }
        }
        when (tab) {
            0 -> LazyVerticalGrid(GridCells.Adaptive(90.dp), Modifier.fillMaxWidth().height(420.dp), contentPadding = PaddingValues(12.dp)) {
                items((0 until count).toList()) { i -> ThumbCell(session, i) { onGo(i) } }
            }
            1 -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                if (bookmarks.isEmpty()) item { Text("No bookmarks yet. Tap the bookmark icon while reading.", Modifier.padding(16.dp)) }
                items(bookmarks) { b ->
                    Row(Modifier.fillMaxWidth().clickable { onGo(b.page) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bookmark, null)
                        Spacer(Modifier.width(12.dp))
                        Text("Page ${b.page + 1}", Modifier.weight(1f))
                        IconButton({ scope.launch { vm.dao.removeBookmark(b.path, b.page) } }) { Icon(Icons.Filled.Close, "Remove") }
                    }
                }
            }
            else -> Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(q, { q = it }, Modifier.weight(1f), singleLine = true, label = { Text("Search text") })
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (q.isNotBlank()) scope.launch {
                                busy = true
                                results = runCatching { PdfSearch.find(file, q.trim()) }.getOrDefault(emptyList())
                                busy = false
                            }
                        },
                        enabled = !busy
                    ) { Text("Find") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                val r = results
                if (r != null && !busy) {
                    if (r.isEmpty()) Text("No results (scanned pages have no searchable text).", Modifier.padding(top = 12.dp))
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(r) { (page, snip) ->
                            Column(Modifier.fillMaxWidth().clickable { onGo(page) }.padding(vertical = 8.dp)) {
                                Text("Page ${page + 1}", style = MaterialTheme.typography.labelLarge)
                                Text(snip, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThumbCell(session: PdfSession?, i: Int, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, session, i) {
        value = try { session?.render(i, 160) } catch (e: Exception) { null }
    }
    Column(Modifier.padding(4.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        else Box(Modifier.fillMaxWidth().aspectRatio(0.7f).background(Color.Gray.copy(alpha = .2f)))
        Text("${i + 1}", style = MaterialTheme.typography.labelSmall)
    }
}
