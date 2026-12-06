package com.harsh.pdfhinditranslator.pdf_import

import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.core.Patterns
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Extracts selectable text from one PDF page and rebuilds structure
 * (headings, paragraphs, list items, tables) from font size, bold and spacing.
 */
class PageTextExtractor {

    private class Word(val text: String, val x: Float, val xEnd: Float, val y: Float, val size: Float, val bold: Boolean)

    private class Line(val words: List<Word>) {
        val y = words.first().y
        val x0 = words.first().x
        val size = words.map { it.size }.average().toFloat()
        val bold = words.count { it.bold } > words.size / 2
        val cells: List<String> by lazy {
            val out = ArrayList<StringBuilder>()
            var prev: Word? = null
            for (w in words) {
                val p = prev
                if (p == null || w.x - p.xEnd > size * 1.6f) out.add(StringBuilder(w.text))
                else out.last().append(' ').append(w.text)
                prev = w
            }
            out.map { it.toString() }
        }
        val text: String get() = cells.joinToString(" ").trim()
    }

    private class Stripper : PDFTextStripper() {
        val words = ArrayList<Word>()

        init { setSortByPosition(true) }

        override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
            if (textPositions.isEmpty() || text.isBlank()) return
            val first = textPositions.first()
            val last = textPositions.last()
            val size = textPositions.map { it.fontSizeInPt }.average().toFloat()
            val bold = textPositions.count { (it.font?.name ?: "").contains("bold", true) } > textPositions.size / 2
            words.add(Word(text.trim(), first.xDirAdj, last.xDirAdj + last.widthDirAdj, first.yDirAdj, if (size <= 0f) 10f else size, bold))
        }
    }

    fun extract(doc: PDDocument, pageIndex: Int): List<Block> {
        val s = Stripper()
        s.setStartPage(pageIndex + 1)
        s.setEndPage(pageIndex + 1)
        s.getText(doc)
        if (s.words.isEmpty()) return emptyList()
        return Builder(group(s.words)).build()
    }

    private fun group(words: List<Word>): List<Line> {
        val lines = ArrayList<MutableList<Word>>()
        for (w in words) {
            val cur = lines.lastOrNull()
            if (cur != null && abs(cur.last().y - w.y) < maxOf(w.size, cur.last().size) * 0.45f && w.x >= cur.last().x - 1f) cur.add(w)
            else lines.add(mutableListOf(w))
        }
        return lines.map { Line(it) }
    }

    private class Builder(val lines: List<Line>) {
        val out = ArrayList<Block>()
        val body: Float
        val boldDoc: Boolean
        var para: StringBuilder? = null
        var paraX = 0f
        var prev: Line? = null
        var listIdx = -1
        var listX = 0f
        var heading: StringBuilder? = null
        var headingSize = 0f
        var headingLevel = 3

        init {
            body = lines.groupBy { (it.size * 2).roundToInt() }
                .maxByOrNull { e -> e.value.sumOf { it.text.length } }?.value?.first()?.size ?: 10f
            boldDoc = lines.count { it.bold } > lines.size * 0.6
        }

        fun build(): List<Block> {
            var i = 0
            while (i < lines.size) {
                val ln = lines[i]
                if (isRow(ln)) {
                    var j = i
                    val rows = ArrayList<List<String>>()
                    while (j < lines.size && isRow(lines[j]) && (rows.isEmpty() || abs(lines[j].cells.size - rows.last().size) <= 1)) {
                        rows.add(lines[j].cells); j++
                    }
                    if (rows.size >= 2) {
                        flush()
                        out.add(Block(BlockType.TABLE, rows = rows))
                        prev = lines[j - 1]
                        i = j
                        continue
                    }
                }
                line(ln)
                i++
            }
            flush()
            return out
        }

        fun isRow(l: Line): Boolean {
            val c = l.cells
            if (c.size < 2) return false
            if (c[0].matches(Regex("^(\\d{1,3}[.)]|[•▪◦●\\-–*])$"))) return false
            return c.all { it.length <= 60 }
        }

        fun flushPara() {
            val p = para
            if (p != null && p.isNotBlank()) out.add(Block(BlockType.PARA, p.toString().trim()))
            para = null
        }

        fun flushHeading() {
            val h = heading
            if (h != null && h.isNotBlank()) out.add(Block(BlockType.HEADING, h.toString().trim(), level = headingLevel))
            heading = null
        }

        fun flush() { flushPara(); flushHeading(); listIdx = -1 }

        fun join(a: String, b: String): String =
            if (a.endsWith("-") && b.isNotEmpty() && b[0].isLowerCase()) a.dropLast(1) + b else "$a $b"

        fun isHeading(ln: Line, text: String): Boolean {
            if (text.length > 160) return false
            if (Patterns.LIST.matches(text)) return false
            val bigger = ln.size >= body * 1.18f
            val boldShort = !boldDoc && ln.bold && text.length <= 100 && !text.endsWith(".") && ln.size >= body * 0.95f
            return bigger || boldShort
        }

        fun line(ln: Line) {
            val text = ln.text
            if (text.isEmpty()) return
            val pv = prev
            val gap = if (pv == null) 0f else ln.y - pv.y
            val newPar = pv == null || gap > ln.size * 1.75f || gap < -ln.size

            if (isHeading(ln, text)) {
                val h = heading
                if (h != null && abs(headingSize - ln.size) < 0.6f && !newPar) {
                    h.append(' ').append(text)
                } else {
                    flush()
                    heading = StringBuilder(text)
                    headingSize = ln.size
                    headingLevel = when {
                        ln.size >= body * 1.6f -> 1
                        ln.size >= body * 1.3f -> 2
                        else -> 3
                    }
                }
                prev = ln
                return
            }
            flushHeading()

            val m = Patterns.LIST.matchEntire(text)
            if (m != null) {
                flushPara()
                out.add(Block(BlockType.LIST, m.groupValues[2].trim(), marker = m.groupValues[1]))
                listIdx = out.lastIndex
                listX = ln.x0
                prev = ln
                return
            }
            if (listIdx >= 0 && !newPar && ln.x0 > listX + 2f) {
                val b = out[listIdx]
                out[listIdx] = b.copy(text = join(b.text, text))
                prev = ln
                return
            }
            listIdx = -1
            val p = para
            val endsSentence = p != null && p.isNotEmpty() && p.last() in ".!?:"
            if (p == null || newPar || (endsSentence && ln.x0 > paraX + ln.size * 0.8f)) {
                flushPara()
                para = StringBuilder(text)
                paraX = ln.x0
            } else {
                val joined = join(p.toString(), text)
                p.setLength(0)
                p.append(joined)
            }
            prev = ln
        }
    }
}
