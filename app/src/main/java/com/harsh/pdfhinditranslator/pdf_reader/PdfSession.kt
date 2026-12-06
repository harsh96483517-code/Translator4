package com.harsh.pdfhinditranslator.pdf_reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Thin PdfRenderer wrapper (PdfRenderer allows one open page at a time, hence the mutex). */
class PdfSession(file: File) : AutoCloseable {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val r = PdfRenderer(pfd)
    private val lock = Mutex()
    val pageCount: Int = r.pageCount

    suspend fun render(i: Int, widthPx: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            r.openPage(i).use { p ->
                val h = (widthPx.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    suspend fun ratio(i: Int): Float = lock.withLock {
        withContext(Dispatchers.IO) { r.openPage(i).use { it.height.toFloat() / it.width } }
    }

    override fun close() {
        try { r.close() } catch (_: Exception) { }
        try { pfd.close() } catch (_: Exception) { }
    }
}

object BitmapCache : LruCache<String, Bitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

object PdfSearch {
    /** Returns (0-based page, snippet) for pages containing the query. */
    suspend fun find(file: File, q: String, limit: Int = 100): List<Pair<Int, String>> = withContext(Dispatchers.IO) {
        val out = ArrayList<Pair<Int, String>>()
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val s = PDFTextStripper()
            for (p in 1..doc.numberOfPages) {
                ensureActive()
                s.setStartPage(p)
                s.setEndPage(p)
                val t = s.getText(doc)
                val i = t.indexOf(q, ignoreCase = true)
                if (i >= 0) {
                    val st = (i - 30).coerceAtLeast(0)
                    out.add((p - 1) to t.substring(st, minOf(t.length, i + q.length + 50)).replace('\n', ' '))
                    if (out.size >= limit) break
                }
            }
        }
        out
    }
}
