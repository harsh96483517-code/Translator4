package com.harsh.pdfhinditranslator.pdf_generator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.core.LayoutMode
import com.harsh.pdfhinditranslator.core.PageSizeOpt
import java.io.File
import java.io.FileOutputStream

class FontMissingException(msg: String) : Exception(msg)
class Fonts(val reg: Typeface, val bold: Typeface)

object HindiFont {
    /** Loads Noto Sans Devanagari (or any Devanagari TTF) from assets/fonts. Fails loudly if absent. */
    fun load(ctx: Context): Fonts {
        val names = (ctx.assets.list("fonts") ?: emptyArray()).filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
        if (names.isEmpty()) {
            throw FontMissingException("Hindi font missing. Add NotoSansDevanagari-Regular.ttf (and optionally NotoSansDevanagari-Bold.ttf) to app/src/main/assets/fonts/ and rebuild the app.")
        }
        val regName = names.firstOrNull { it.contains("regular", true) } ?: names.firstOrNull { !it.contains("bold", true) } ?: names.first()
        val boldName = names.firstOrNull { it.contains("bold", true) && !it.contains("semi", true) && !it.contains("extra", true) }
        val reg = try {
            Typeface.createFromAsset(ctx.assets, "fonts/$regName")
        } catch (e: Exception) {
            throw FontMissingException("Font $regName could not be loaded: ${e.message}")
        }
        val bold = boldName?.let { runCatching { Typeface.createFromAsset(ctx.assets, "fonts/$it") }.getOrNull() }
            ?: Typeface.create(reg, Typeface.BOLD)
        val p = Paint().apply { typeface = reg }
        if (!p.hasGlyph("क") || !p.hasGlyph("ा")) {
            throw FontMissingException("The font $regName has no Devanagari glyphs. Use Noto Sans Devanagari.")
        }
        return Fonts(reg, bold)
    }
}

/**
 * Builds a brand-new Hindi PDF with Android's PdfDocument. Text is shaped by StaticLayout (HarfBuzz),
 * so conjuncts and matras render correctly; the font subset is embedded by the PDF backend.
 */
class HindiPdfWriter(private val fonts: Fonts, private val cfg: Cfg) {
    data class Cfg(val fontSize: Float, val layout: LayoutMode, val pageSize: PageSizeOpt, val margin: Float = 46f)

    private val pdf = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var cv: Canvas? = null
    private var pw = cfg.pageSize.w
    private var ph = cfg.pageSize.h
    private var y = 0f
    var pageCount = 0
        private set
    private val base = cfg.fontSize
    private val contentW: Int get() = (pw - 2 * cfg.margin).toInt()
    private val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f; color = 0xFF777777.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT
    }

    private fun open() {
        pageCount++
        val info = PdfDocument.PageInfo.Builder(pw, ph, pageCount).create()
        val p = pdf.startPage(info)
        page = p
        cv = p.canvas
        y = cfg.margin
    }

    private fun closePage() {
        val p = page ?: return
        cv!!.drawText(pageCount.toString(), pw / 2f, ph - cfg.margin / 2f + 3f, numPaint)
        pdf.finishPage(p)
        page = null
        cv = null
    }

    private fun ensure(h: Float) {
        if (page == null) open() else if (y + h > ph - cfg.margin) { closePage(); open() }
    }

    private fun tp(size: Float, tf: Typeface, color: Int) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = tf; this.color = color }

    private fun lay(t: CharSequence, p: TextPaint, w: Int, mult: Float = 1.3f): StaticLayout =
        StaticLayout.Builder.obtain(t, 0, t.length, p, w.coerceAtLeast(20))
            .setLineSpacing(0f, mult).setIncludePad(true)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()

    /** Draws a layout line by line so long paragraphs break across pages. */
    private fun flow(l: StaticLayout, x: Float, keepFirst: Float = 0f) {
        for (i in 0 until l.lineCount) {
            val top = l.getLineTop(i)
            val bot = l.getLineBottom(i)
            val h = (bot - top).toFloat()
            ensure(h + if (i == 0) keepFirst else 0f)
            val c = cv!!
            c.save()
            c.translate(x, y - top)
            c.clipRect(0f, top - 2f, l.width.toFloat(), bot + 2f)
            l.draw(c)
            c.restore()
            y += h
        }
    }

    /** Called before the content of each source page. In ORIGINAL layout this starts a new page of the source size. */
    fun beginSourcePage(w: Int, h: Int) {
        if (cfg.layout != LayoutMode.ORIGINAL) return
        closePage()
        pw = w.coerceIn(300, 1500)
        ph = h.coerceIn(300, 2000)
    }

    /** Forces the following blocks (the summary) to start on a fresh page. */
    fun startNewSection() {
        closePage()
        pw = cfg.pageSize.w
        ph = cfg.pageSize.h
    }

    fun add(b: Block) {
        when (b.type) {
            BlockType.HEADING -> heading(b)
            BlockType.PARA -> para(b)
            BlockType.LIST -> list(b)
            BlockType.TABLE -> table(b)
            BlockType.NOTICE -> notice(b)
        }
    }

    private fun heading(b: Block) {
        if (b.text.isBlank()) return
        val size = base * when (b.level) { 1 -> 1.7f; 2 -> 1.4f; else -> 1.2f }
        val l = lay(b.text, tp(size, fonts.bold, 0xFF1B1646.toInt()), contentW)
        ensure(l.getLineBottom(0) + base * 3f)
        if (y > cfg.margin) y += base * 0.7f
        flow(l, cfg.margin)
        y += base * 0.3f
    }

    private fun para(b: Block) {
        if (b.text.isBlank()) return
        flow(lay(b.text, tp(base, fonts.reg, Color.BLACK), contentW), cfg.margin)
        y += base * 0.4f
        if (b.original.isNotBlank()) {
            flow(lay(b.original, tp(base * 0.78f, Typeface.DEFAULT, 0xFF6B6B7B.toInt()), contentW, 1.2f), cfg.margin)
            y += base * 0.4f
        }
        y += base * 0.2f
    }

    private fun list(b: Block) {
        if (b.text.isBlank()) return
        val mp = tp(base, fonts.reg, Color.BLACK)
        val marker = if (b.marker.isBlank()) "•" else b.marker
        val indent = maxOf(base * 1.6f, mp.measureText(marker) + base * 0.6f)
        val l = lay(b.text, mp, (contentW - indent).toInt())
        ensure(l.getLineBottom(0).toFloat())
        val m = lay(marker, mp, indent.toInt())
        val c = cv!!
        c.save(); c.translate(cfg.margin, y); m.draw(c); c.restore()
        flow(l, cfg.margin + indent)
        y += base * 0.3f
        if (b.original.isNotBlank()) {
            flow(lay(b.original, tp(base * 0.78f, Typeface.DEFAULT, 0xFF6B6B7B.toInt()), contentW - indent.toInt(), 1.2f), cfg.margin + indent)
        }
        y += base * 0.1f
    }

    private fun notice(b: Block) {
        if (b.text.isBlank()) return
        flow(lay(b.text, tp(base * 0.95f, fonts.bold, 0xFFB3261E.toInt()), contentW), cfg.margin)
        y += base * 0.5f
    }

    private fun table(b: Block) {
        val rows = b.rows.filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val colW = contentW / cols.toFloat()
        val pad = 4f
        val p = tp(base * 0.9f, fonts.reg, Color.BLACK)
        val border = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = 0xFF888888.toInt() }
        y += base * 0.3f
        for (r in rows) {
            val ls = (0 until cols).map { c -> lay(r.getOrElse(c) { "" }, p, (colW - 2 * pad).toInt()) }
            val rowH = ls.maxOf { it.height } + 2 * pad
            if (rowH > ph - 2 * cfg.margin) {
                for (l in ls) if (l.text.isNotBlank()) flow(l, cfg.margin)
                continue
            }
            ensure(rowH)
            val c = cv!!
            for ((i, l) in ls.withIndex()) {
                val x = cfg.margin + i * colW
                c.drawRect(x, y, x + colW, y + rowH, border)
                c.save(); c.translate(x + pad, y + pad); l.draw(c); c.restore()
            }
            y += rowH
        }
        y += base * 0.6f
    }

    fun finish(out: File) {
        closePage()
        if (pageCount == 0) {
            add(Block(BlockType.NOTICE, "(इस दस्तावेज़ में अनुवाद के लिए कोई सामग्री नहीं मिली।)"))
            closePage()
        }
        FileOutputStream(out).use { pdf.writeTo(it) }
        pdf.close()
    }
}
