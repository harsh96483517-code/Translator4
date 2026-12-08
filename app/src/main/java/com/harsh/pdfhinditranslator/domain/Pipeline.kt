package com.harsh.pdfhinditranslator.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.harsh.pdfhinditranslator.app
import com.harsh.pdfhinditranslator.core.*
import com.harsh.pdfhinditranslator.data.AppDb
import com.harsh.pdfhinditranslator.data.HistoryEntity
import com.harsh.pdfhinditranslator.ocr_engine.OcrEngine
import com.harsh.pdfhinditranslator.pdf_generator.FontMissingException
import com.harsh.pdfhinditranslator.pdf_generator.HindiFont
import com.harsh.pdfhinditranslator.pdf_generator.HindiPdfWriter
import com.harsh.pdfhinditranslator.pdf_import.PageTextExtractor
import com.harsh.pdfhinditranslator.summary_engine.HindiSummary
import com.harsh.pdfhinditranslator.summary_engine.Summarizer
import com.harsh.pdfhinditranslator.translation_engine.*
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

sealed class Outcome {
    object Done : Outcome()
    object Review : Outcome()
    data class Failed(val message: String) : Outcome()
}

/**
 * Page-by-page pipeline: extract/OCR -> translate -> generate PDF -> summary.
 * Every finished page is checkpointed in work/<docId>, so an interrupted or cancelled job resumes.
 */
class TranslationPipeline(private val ctx: Context) {
    private val dao = AppDb.get(ctx).dao()

    suspend fun run(docId: String, opts: TranslateOptions): Outcome {
        val doc = dao.docOnce(docId) ?: return Outcome.Failed("Document not found.")
        val file = File(doc.originalPath)
        if (!file.exists()) return Outcome.Failed("The imported PDF file is missing from app storage. Remove it and import again.")
        val pages = try {
            if (opts.allPages) (1..doc.pageCount).toList() else PageRange.parse(opts.rangeText, doc.pageCount)
        } catch (e: IllegalArgumentException) {
            return Outcome.Failed(e.message ?: "Invalid page range")
        }
        if (Dirs.free(ctx) < 80L * 1024 * 1024) {
            return Outcome.Failed("Not enough free storage (at least 80 MB needed). Free some space and retry.")
        }
        val fonts = try { HindiFont.load(ctx) } catch (e: FontMissingException) { return Outcome.Failed(e.message ?: "Hindi font missing") }

        val settings = ctx.app.prefs.state.value
        val work = Dirs.work(ctx, docId)
        val sig = "${opts.quality}|${opts.includeEnglish}|${settings.online}|${settings.engine}"
        val sigFile = File(work, "sig.txt")
        if (sigFile.exists() && sigFile.readText() != sig) {
            work.listFiles { f -> f.name.startsWith("t") && f.name.endsWith(".json") }?.forEach { it.delete() }
        }
        sigFile.writeText(sig)

        val total = pages.size
        val t0 = SystemClock.elapsedRealtime()
        val totalUnits = total * 6.0 + (if (opts.includeSummary) maxOf(3.0, total * 0.5) else 0.0)
        var done = 0.0

        suspend fun report(stage: String, cur: Int, add: Double) {
            done += add
            val pct = (done / totalUnits * 100).toInt().coerceIn(0, 99)
            val el = SystemClock.elapsedRealtime() - t0
            val eta = if (done > 1.0 && el > 3000) (el / done * (totalUnits - done) / 1000).toInt() else -1
            dao.progress(docId, stage, cur, total, pct, eta)
        }

        // ---------- Phase A: text extraction / OCR ----------
        var ocrPages = 0
        val pd = try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            return Outcome.Failed("This PDF is password-protected. Remove the password and import it again.")
        } catch (e: IOException) {
            return Outcome.Failed("The PDF could not be opened (corrupted?): ${e.message}")
        }
        var ocr: OcrEngine? = null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            val extractor = PageTextExtractor()
            for ((i, p) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                val cf = File(work, "e$p.json")
                var data: PageData? = if (cf.exists()) runCatching { PageData.decode(cf.readText()) }.getOrNull()?.takeIf { it.err == null } else null
                var stage = "TEXT_EXTRACTION"
                if (data == null) {
                    var w = 595
                    var h = 842
                    try {
                        val pg = pd.getPage(p - 1)
                        w = pg.mediaBox.width.toInt()
                        h = pg.mediaBox.height.toInt()
                        if (pg.rotation == 90 || pg.rotation == 270) { val t = w; w = h; h = t }
                    } catch (_: Exception) { }
                    report(stage, i + 1, 0.0)
                    var blocks: List<Block> = try {
                        extractor.extract(pd, p - 1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                    var err: String? = null
                    var isOcr = false
                    val chars = blocks.sumOf { it.text.length + it.rows.sumOf { r -> r.sumOf { c -> c.length } } }
                    if (chars < 20) {
                        stage = "OCR"
                        report(stage, i + 1, 0.0)
                        try {
                            if (renderer == null) {
                                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                                renderer = PdfRenderer(pfd!!)
                            }
                            if (ocr == null) ocr = OcrEngine()
                            blocks = ocrPage(renderer!!, ocr!!, p - 1)
                            isOcr = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            err = "OCR failed: ${e.message ?: e.javaClass.simpleName}"
                        }
                    }
                    data = PageData(w, h, isOcr, err, blocks)
                    cf.writeText(data.encode())
                } else if (data.ocr) {
                    stage = "OCR"
                }
                if (data.ocr) ocrPages++
                report(stage, i + 1, 1.0)
            }
        } finally {
            try { pd.close() } catch (_: Exception) { }
            try { renderer?.close() } catch (_: Exception) { }
            try { pfd?.close() } catch (_: Exception) { }
            ocr?.close()
        }

        if (opts.previewOcr && ocrPages > 0 && !opts.skipReview) {
            dao.setOptions(docId, opts.toJson())
            dao.setOcrPages(docId, ocrPages)
            dao.setStatus(docId, "OCR_REVIEW", null)
            return Outcome.Review
        }

        // ---------- Phase B: translation ----------
        val failed = sortedMapOf<Int, String>()
        val provider: TranslationProvider = when {
            settings.online -> LibreProvider(settings.endpoint, settings.apiKey)
            settings.engine == 1 -> IndicTrans2Provider(ctx.app.indic)
            else -> MlKitProvider(ctx.app.models)
        }
        var warning: String? = null
        try {
            report("MODEL_DOWNLOAD", 0, 0.0)
            try {
                provider.prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return Outcome.Failed(
                    if (settings.online) "Online provider is not usable: ${e.message}"
                    else (e.message ?: "The Hindi translation model is not available.")
                )
            }
            if (provider is MlKitProvider) ctx.app.models.refresh() // publish the fresh model status to the UI right away
            val tt = TextTranslator(provider, opts.quality)

            for ((i, p) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                val tf = File(work, "t$p.json")
                if (!tf.exists()) {
                    val e = PageData.decode(File(work, "e$p.json").readText())
                    if (e.err != null) {
                        failed[p] = e.err
                    } else {
                        try {
                            val out = e.blocks.map { tt.translateBlock(it, opts.includeEnglish) }
                            tf.writeText(PageData(e.w, e.h, e.ocr, null, out).encode())
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            failed[p] = ex.message ?: ex.javaClass.simpleName
                        }
                    }
                }
                report("TRANSLATION", i + 1, 4.0)
            }
            if (failed.size == total) {
                return Outcome.Failed("Translation failed for every page. First error: ${failed.values.first()}")
            }

            // ---------- Phase C: Hindi PDF ----------
            val cfg = HindiPdfWriter.Cfg(opts.fontSize.toFloat(), opts.layout, opts.pageSize)
            val writer = HindiPdfWriter(fonts, cfg)
            for ((i, p) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                val e = PageData.decode(File(work, "e$p.json").readText())
                writer.beginSourcePage(e.w, e.h)
                val tf = File(work, "t$p.json")
                if (tf.exists()) {
                    val t = PageData.decode(tf.readText())
                    if (t.blocks.isEmpty()) writer.add(Block(BlockType.NOTICE, "(पृष्ठ $p पर कोई पाठ नहीं मिला — पृष्ठ खाली है या केवल चित्र हैं।)"))
                    else t.blocks.forEach { writer.add(it) }
                } else {
                    writer.add(Block(BlockType.NOTICE, "⚠ पृष्ठ $p का अनुवाद विफल रहा: ${failed[p] ?: "अज्ञात त्रुटि"}। नीचे मूल अंग्रेज़ी पाठ दिया गया है।"))
                    e.blocks.forEach { writer.add(it) }
                }
                report("PDF_GENERATION", i + 1, 1.0)
            }

            // ---------- Phase D: summary ----------
            var sb: List<Block> = emptyList()
            if (opts.includeSummary) {
                report("SUMMARY", total, 0.0)
                try {
                    val src = pages.mapNotNull { p ->
                        val d = PageData.decode(File(work, "e$p.json").readText())
                        if (d.err != null) null else p to d.blocks
                    }
                    val draft = Summarizer.build(src)
                    val (blocks, fails) = HindiSummary.toBlocks(draft, tt)
                    sb = blocks
                    if (fails > 0) warning = "सारांश के $fails वाक्य अनुवाद नहीं हो सके; वे अंग्रेज़ी में [EN] के साथ दिखाए गए हैं।"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warning = "Summary could not be generated: ${e.message}"
                    sb = listOf(
                        Block(BlockType.HEADING, HindiSummary.TITLE, level = 1),
                        Block(BlockType.NOTICE, "⚠ सारांश बनाने में त्रुटि: ${e.message ?: "अज्ञात"}")
                    )
                }
                writer.startNewSection()
                sb.forEach { writer.add(it) }
                report("SUMMARY", total, maxOf(3.0, total * 0.5))
            }
            val summaryBlocks = sb

            // ---------- Save ----------
            val latest = dao.docOnce(docId) ?: doc
            latest.translatedPath?.let { File(it).delete() }
            latest.summaryPath?.let { File(it).delete() }
            val base = Dirs.safeName(latest.name)
            val outFile = File(Dirs.translated(ctx), "${base}_hindi.pdf")
            var sumFile: File? = null
            try {
                writer.finish(outFile)
                if (opts.includeSummary) {
                    val sf = File(Dirs.summary(ctx), "${base}_summary_hindi.pdf")
                    val sw = HindiPdfWriter(fonts, cfg.copy(layout = LayoutMode.CLEAN))
                    summaryBlocks.forEach { sw.add(it) }
                    sw.finish(sf)
                    sumFile = sf
                }
            } catch (e: IOException) {
                outFile.delete()
                return Outcome.Failed("The PDF could not be saved (storage full?): ${e.message}")
            }

            dao.upsert(
                (dao.docOnce(docId) ?: latest).copy(
                    status = "DONE", stage = "DONE", curPage = total, totalPages = total, percent = 100, etaSec = 0,
                    translatedPath = outFile.path, summaryPath = sumFile?.path,
                    failedPages = failed.keys.joinToString(","), ocrPages = ocrPages, error = warning,
                    optionsJson = opts.toJson()
                )
            )
            dao.insertHistory(
                HistoryEntity(
                    docId = docId, name = latest.name, finishedAt = System.currentTimeMillis(),
                    status = if (failed.isEmpty()) "DONE" else "DONE_WITH_ERRORS",
                    pagesDone = total - failed.size, pagesTotal = total, failedCount = failed.size, outputPath = outFile.path
                )
            )
        } finally {
            provider.close()
        }
        if (failed.isEmpty()) Dirs.wipe(work)
        return Outcome.Done
    }

    private suspend fun ocrPage(r: PdfRenderer, ocr: OcrEngine, idx: Int): List<Block> {
        val bmp: Bitmap = r.openPage(idx).use { pg ->
            val scale = 1600f / pg.width
            val h = (pg.height * scale).toInt().coerceIn(1, 4200)
            val b = Bitmap.createBitmap(1600, h, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            b
        }
        try {
            return ocr.recognize(bmp)
        } finally {
            bmp.recycle()
        }
    }
}
