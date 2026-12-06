package com.harsh.pdfhinditranslator.pdf_reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt

class ReaderState(val listState: LazyListState, initialDark: Boolean) {
    var zoom by mutableFloatStateOf(1f)
    var dark by mutableStateOf(initialDark)
}

@Composable
fun rememberReaderState(dark: Boolean): ReaderState {
    val ls = rememberLazyListState()
    return remember { ReaderState(ls, dark) }
}

private val INVERT = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
)

private fun Modifier.zoomGesture(onZoom: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val ev = awaitPointerEvent()
            if (ev.changes.size >= 2) {
                val z = ev.calculateZoom()
                if (z != 1f) {
                    onZoom(z)
                    ev.changes.forEach { it.consume() }
                }
            }
        } while (ev.changes.any { it.pressed })
    }
}

@Composable
fun PdfPagesView(file: File, rs: ReaderState, modifier: Modifier = Modifier, onSession: (PdfSession?) -> Unit = {}) {
    val session = remember(file.path) { runCatching { PdfSession(file) }.getOrNull() }
    DisposableEffect(session) {
        onSession(session)
        onDispose { session?.close() }
    }
    if (session == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("This PDF could not be opened (missing or corrupted).")
        }
        return
    }
    BoxWithConstraints(modifier) {
        val screenW = maxWidth
        val zoomQ = (rs.zoom * 4).roundToInt() / 4f
        val wDp = screenW * zoomQ
        val widthPx = with(LocalDensity.current) { wDp.roundToPx() }.coerceIn(200, 2400)
        val ratio0 by produceState(1.414f, session) { value = runCatching { session.ratio(0) }.getOrDefault(1.414f) }
        Box(
            Modifier.fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .zoomGesture { rs.zoom = (rs.zoom * it).coerceIn(1f, 4f) }
        ) {
            LazyColumn(
                Modifier.width(wDp).fillMaxHeight(),
                state = rs.listState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items((0 until session.pageCount).toList(), key = { it }) { i ->
                    PageItem(session, file, i, widthPx, ratio0, rs.dark)
                }
            }
        }
    }
}

@Composable
private fun PageItem(session: PdfSession, file: File, i: Int, widthPx: Int, defRatio: Float, dark: Boolean) {
    val key = "${file.path}:${file.lastModified()}:$i:$widthPx"
    val bmp by produceState<Bitmap?>(BitmapCache.get(key), key) {
        if (value == null) {
            value = try {
                session.render(i, widthPx).also { BitmapCache.put(key, it) }
            } catch (e: Exception) {
                null
            }
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            b.asImageBitmap(), "Page ${i + 1}", Modifier.fillMaxWidth(),
            contentScale = ContentScale.FillWidth, colorFilter = if (dark) INVERT else null
        )
    } else {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f / defRatio).background(Color.White.copy(alpha = .3f)),
            contentAlignment = Alignment.Center
        ) { CircularProgressIndicator(Modifier.size(24.dp)) }
    }
}
