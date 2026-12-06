package com.harsh.pdfhinditranslator.core

import org.json.JSONArray
import org.json.JSONObject

enum class BlockType { HEADING, PARA, LIST, TABLE, NOTICE }

/** One structural unit of a page (heading, paragraph, list item, table or notice). */
data class Block(
    val type: BlockType,
    val text: String = "",
    val original: String = "",
    val marker: String = "",
    val level: Int = 1,
    val rows: List<List<String>> = emptyList()
)

object Patterns {
    val LIST = Regex("^\\s*([•▪◦●■\\-–*]|\\d{1,3}[.)]|[a-zA-Z][.)]|\\(\\w{1,3}\\))\\s+(.+)$", RegexOption.DOT_MATCHES_ALL)
}

object BlockJson {
    fun encode(blocks: List<Block>): String {
        val arr = JSONArray()
        blocks.forEach { b ->
            val o = JSONObject()
            o.put("t", b.type.name)
            o.put("x", b.text)
            o.put("o", b.original)
            o.put("m", b.marker)
            o.put("l", b.level)
            val rows = JSONArray()
            b.rows.forEach { r ->
                val ra = JSONArray()
                r.forEach { ra.put(it) }
                rows.put(ra)
            }
            o.put("r", rows)
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(s: String): List<Block> {
        val arr = JSONArray(s)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ra = o.getJSONArray("r")
            val rows = (0 until ra.length()).map { j ->
                val r = ra.getJSONArray(j)
                (0 until r.length()).map { r.getString(it) }
            }
            Block(BlockType.valueOf(o.getString("t")), o.getString("x"), o.getString("o"), o.getString("m"), o.getInt("l"), rows)
        }
    }
}

/** Cached result for one source page (also used as the resume checkpoint). */
data class PageData(val w: Int, val h: Int, val ocr: Boolean, val err: String?, val blocks: List<Block>) {
    fun encode(): String = JSONObject()
        .put("w", w).put("h", h).put("ocr", ocr)
        .put("err", err ?: JSONObject.NULL)
        .put("b", JSONArray(BlockJson.encode(blocks)))
        .toString()

    companion object {
        fun decode(s: String): PageData {
            val o = JSONObject(s)
            return PageData(
                o.getInt("w"), o.getInt("h"), o.getBoolean("ocr"),
                if (o.isNull("err")) null else o.getString("err"),
                BlockJson.decode(o.getJSONArray("b").toString())
            )
        }
    }
}

enum class PageSizeOpt(val label: String, val w: Int, val h: Int) {
    A4("A4", 595, 842), A3("A3", 842, 1191), LETTER("Letter", 612, 792)
}

enum class LayoutMode { CLEAN, ORIGINAL }
enum class Quality { FAST, BALANCED, BEST }

data class TranslateOptions(
    val allPages: Boolean = true,
    val rangeText: String = "",
    val quality: Quality = Quality.BALANCED,
    val layout: LayoutMode = LayoutMode.CLEAN,
    val pageSize: PageSizeOpt = PageSizeOpt.A4,
    val includeSummary: Boolean = true,
    val includeEnglish: Boolean = false,
    val fontSize: Int = 12,
    val previewOcr: Boolean = false,
    val skipReview: Boolean = false
) {
    fun toJson(): String = JSONObject()
        .put("all", allPages).put("range", rangeText).put("q", quality.name)
        .put("lay", layout.name).put("ps", pageSize.name).put("sum", includeSummary)
        .put("en", includeEnglish).put("fs", fontSize).put("pv", previewOcr).put("skip", skipReview)
        .toString()

    companion object {
        fun fromJson(s: String): TranslateOptions {
            val o = JSONObject(s)
            return TranslateOptions(
                o.optBoolean("all", true), o.optString("range", ""),
                runCatching { Quality.valueOf(o.optString("q", "BALANCED")) }.getOrDefault(Quality.BALANCED),
                runCatching { LayoutMode.valueOf(o.optString("lay", "CLEAN")) }.getOrDefault(LayoutMode.CLEAN),
                runCatching { PageSizeOpt.valueOf(o.optString("ps", "A4")) }.getOrDefault(PageSizeOpt.A4),
                o.optBoolean("sum", true), o.optBoolean("en", false), o.optInt("fs", 12),
                o.optBoolean("pv", false), o.optBoolean("skip", false)
            )
        }
    }
}

object PageRange {
    /** Parses "1-5, 8, 10-12" into sorted 1-based page numbers. */
    fun parse(text: String, total: Int): List<Int> {
        val set = sortedSetOf<Int>()
        text.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
            val m = part.split("-").map { it.trim() }
            val a = m[0].toIntOrNull()
            val b = if (m.size == 2) m[1].toIntOrNull() else a
            if (m.size > 2 || a == null || b == null || a < 1 || b < a || b > total) {
                throw IllegalArgumentException("Invalid page range \"$part\" (document has pages 1–$total)")
            }
            for (i in a..b) set.add(i)
        }
        if (set.isEmpty()) throw IllegalArgumentException("Enter a page range, e.g. 1-5, 8")
        return set.toList()
    }
}
