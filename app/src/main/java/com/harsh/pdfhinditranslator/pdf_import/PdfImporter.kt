package com.harsh.pdfhinditranslator.pdf_import

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.harsh.pdfhinditranslator.core.Dirs
import com.harsh.pdfhinditranslator.data.AppDao
import com.harsh.pdfhinditranslator.data.DocEntity
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

class PdfImporter(private val ctx: Context, private val dao: AppDao) {

    sealed class Result {
        data class Ok(val doc: DocEntity) : Result()
        data class Fail(val name: String, val reason: String) : Result()
    }

    suspend fun import(uri: Uri): Result = withContext(Dispatchers.IO) { importBlocking(uri) }

    private fun importBlocking(uri: Uri): Result {
        val name = queryName(uri) ?: "document.pdf"
        val size = querySize(uri)
        if (size > 0 && Dirs.free(ctx) < size * 2 + 100L * 1024 * 1024) {
            return Result.Fail(name, "Not enough free storage to import this PDF.")
        }
        val id = UUID.randomUUID().toString()
        val dest = File(Dirs.original(ctx), "$id.pdf")
        try {
            val input = ctx.contentResolver.openInputStream(uri) ?: return Result.Fail(name, "Could not open the file.")
            input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: IOException) {
            dest.delete()
            return Result.Fail(name, "Could not copy the file (storage full or unreadable): ${e.message}")
        }
        val head = ByteArray(5)
        val n = try { dest.inputStream().use { it.read(head) } } catch (e: IOException) { -1 }
        if (n < 5 || String(head, Charsets.ISO_8859_1) != "%PDF-") {
            dest.delete()
            return Result.Fail(name, "This is not a valid PDF file.")
        }

        var pages = 0
        var thumbPath: String? = null
        try {
            val pfd = ParcelFileDescriptor.open(dest, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val r = PdfRenderer(pfd)
                try {
                    pages = r.pageCount
                    if (pages > 0) {
                        r.openPage(0).use { pg ->
                            val w = 360
                            val h = (w * pg.height.toFloat() / pg.width).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val tf = File(Dirs.thumbs(ctx), "$id.jpg")
                            FileOutputStream(tf).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                            bmp.recycle()
                            thumbPath = tf.path
                        }
                    }
                } finally { r.close() }
            } finally { pfd.close() }
        } catch (e: SecurityException) {
            dest.delete()
            return Result.Fail(name, "This PDF is password-protected. Remove the password and import it again.")
        } catch (e: Exception) {
            dest.delete()
            return Result.Fail(name, "This PDF looks corrupted and cannot be opened (${e.message ?: e.javaClass.simpleName}).")
        }
        if (pages <= 0) {
            dest.delete()
            return Result.Fail(name, "This PDF has no pages.")
        }
        val kind = detectKind(dest, pages)
        val doc = DocEntity(
            id = id, name = name, originalPath = dest.path, pageCount = pages, sizeBytes = dest.length(),
            thumbPath = thumbPath, kind = kind, addedAt = System.currentTimeMillis(), totalPages = pages
        )
        return Result.Ok(doc)
    }

    /** Samples up to 6 pages across the document to tell text PDFs from scans. */
    private fun detectKind(file: File, pages: Int): String {
        return try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                val idx = (0 until minOf(6, pages)).map { if (pages <= 6) it else it * (pages - 1) / 5 }.distinct()
                val stripper = PDFTextStripper()
                var withText = 0
                for (p in idx) {
                    stripper.setStartPage(p + 1)
                    stripper.setEndPage(p + 1)
                    if (stripper.getText(doc).trim().length >= 20) withText++
                }
                when {
                    withText == idx.size -> "TEXT"
                    withText == 0 -> "SCANNED"
                    else -> "MIXED"
                }
            }
        } catch (e: Exception) {
            "MIXED"
        }
    }

    private fun queryName(uri: Uri): String? =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun querySize(uri: Uri): Long =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
}
