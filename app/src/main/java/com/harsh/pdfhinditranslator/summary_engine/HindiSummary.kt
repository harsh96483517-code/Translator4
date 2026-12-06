package com.harsh.pdfhinditranslator.summary_engine

import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.translation_engine.TextTranslator
import kotlinx.coroutines.CancellationException

/** Turns the English extractive draft into Hindi blocks titled "संपूर्ण PDF का सारांश". */
object HindiSummary {
    const val TITLE = "संपूर्ण PDF का सारांश"

    /** Returns the blocks and the number of items that could not be translated. */
    suspend fun toBlocks(d: Summarizer.Draft, tt: TextTranslator): Pair<List<Block>, Int> {
        var fails = 0
        suspend fun tr(s: String): String = try {
            tt.translate(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fails++
            "[EN] $s"
        }

        val out = ArrayList<Block>()
        fun sec(t: String) { out.add(Block(BlockType.HEADING, t, level = 2)) }
        fun para(t: String) { out.add(Block(BlockType.PARA, t)) }
        fun item(t: String) { out.add(Block(BlockType.LIST, t, marker = "•")) }
        fun ref(p: Int) = " (मूल पृष्ठ $p)"
        fun empty() = para("इस विषय पर दस्तावेज़ में स्पष्ट जानकारी नहीं मिली।")

        out.add(Block(BlockType.HEADING, TITLE, level = 1))
        para("यह सारांश दस्तावेज़ के ${d.pageCount} पृष्ठों (लगभग ${d.words} शब्द) के वास्तविक वाक्यों को चुनकर स्वचालित रूप से बनाया गया है। इसमें कोई नई जानकारी नहीं जोड़ी गई है। पृष्ठ संदर्भ मूल PDF के पृष्ठ क्रमांक हैं।")

        sec("1. पूरे PDF का मुख्य विषय")
        val conceptHi = ArrayList<String>()
        for (c in d.concepts) {
            val h = tr(c).trim()
            conceptHi.add(if (h.isEmpty() || h.equals(c, true)) c else "$h ($c)")
        }
        when {
            d.title != null -> para("दस्तावेज़ का शीर्षक/मुख्य विषय: ${tr(d.title)}")
            conceptHi.isNotEmpty() -> para("इस दस्तावेज़ में मुख्य रूप से इन विषयों की चर्चा है: ${conceptHi.take(4).joinToString(", ")}")
            else -> empty()
        }

        sec("2. महत्वपूर्ण अवधारणाएँ")
        if (conceptHi.isEmpty()) empty() else conceptHi.forEach { item(it) }

        sec("3. मुख्य बिंदु")
        if (d.keyPoints.isEmpty()) empty() else d.keyPoints.forEach { item(tr(it.text) + ref(it.page)) }

        sec("4. महत्वपूर्ण तथ्य और आँकड़े")
        if (d.facts.isEmpty()) empty() else d.facts.forEach { item(tr(it.text) + ref(it.page)) }

        sec("5. महत्वपूर्ण परिभाषाएँ")
        if (d.defs.isEmpty()) empty() else d.defs.forEach { item(tr(it.text) + ref(it.page)) }

        sec("6. महत्वपूर्ण सूत्र")
        if (d.formulas.isEmpty()) para("इस दस्तावेज़ में कोई स्पष्ट सूत्र नहीं मिला।")
        else d.formulas.forEach { item(it.first + ref(it.second)) }

        sec("7. मुख्य निष्कर्ष")
        if (d.conclusionsFallback && d.conclusions.isNotEmpty()) {
            para("दस्तावेज़ में स्पष्ट निष्कर्ष-वाक्य नहीं मिले; नीचे अंतिम भाग के प्रमुख वाक्य दिए गए हैं।")
        }
        if (d.conclusions.isEmpty()) empty() else d.conclusions.forEach { item(tr(it.text) + ref(it.page)) }

        sec("8. सरल शब्दों में संक्षिप्त व्याख्या")
        val top = conceptHi.take(3)
        val intro = if (top.isNotEmpty()) "यह दस्तावेज़ मुख्य रूप से ${top.joinToString(", ")} जैसे विषयों के बारे में है। " else ""
        val stats = "सारांश में ${d.keyPoints.size} मुख्य बिंदु, ${d.facts.size} तथ्य/आँकड़े और ${d.defs.size} परिभाषाएँ शामिल हैं। "
        val extra = d.simple.map { tr(it.text) }.joinToString(" ")
        para((intro + stats + extra).trim())

        return out to fails
    }
}
