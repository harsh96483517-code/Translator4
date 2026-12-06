package com.harsh.pdfhinditranslator.summary_engine

import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.translation_engine.Protector
import kotlin.math.pow

/**
 * Extractive summarizer: it only SELECTS real sentences from the document
 * (spread across the whole document), it never writes new facts.
 */
object Summarizer {
    data class Sent(val text: String, val page: Int, val seg: Int, val ord: Int, val score: Double)

    data class Draft(
        val title: String?,
        val concepts: List<String>,
        val keyPoints: List<Sent>,
        val facts: List<Sent>,
        val defs: List<Sent>,
        val formulas: List<Pair<String, Int>>,
        val conclusions: List<Sent>,
        val conclusionsFallback: Boolean,
        val simple: List<Sent>,
        val pageCount: Int,
        val words: Int
    )

    private val STOP = ("a an the and or but if then else of to in on at by for with from as is are was were be been being this that these those " +
        "it its into than so such not no nor can could may might will would shall should do does did has have had having which who whom whose what when " +
        "where why how also more most other some any each both few many much very just only over under between about above below up down out off again " +
        "further once here there all own same too their them they he she his her him you your we our us i my me one two three").split(" ").toHashSet()
    private val WORD = Regex("[A-Za-z][A-Za-z'-]{2,}")
    private val FACT_RE = Regex(
        "(%|percent|per cent|[\\$₹€£]|\\b(million|billion|trillion|crore|lakh|thousand)\\b|\\b(1[5-9]|20)\\d{2}\\b|\\b\\d+\\.\\d+\\b|" +
            "\\b\\d+\\s?(km|kg|m|cm|mm|g|mg|ml|l|hz|mhz|ghz|gb|mb|kb|years?|days?|hours?|minutes?|seconds?)\\b)", RegexOption.IGNORE_CASE
    )
    private val DEF_RE = Regex(
        "\\b(is defined as|are defined as|refers to|refer to|is known as|are known as|is called|are called|can be defined as|" +
            "is the (process|study|science|ability|measure|method|act)|stands for)\\b", RegexOption.IGNORE_CASE
    )
    private val CONC_RE = Regex(
        "\\b(in conclusion|to conclude|in summary|to summarize|overall|therefore|thus|hence|consequently|as a result|we conclude|" +
            "it can be concluded|results show|findings (show|suggest|indicate)|this shows|this demonstrates)\\b", RegexOption.IGNORE_CASE
    )

    private fun tokens(s: String): List<String> =
        WORD.findAll(s.lowercase()).map { it.value }.filter { it !in STOP && it.length >= 3 }.toList()

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val i = a.count { it in b }
        return i.toDouble() / (a.size + b.size - i)
    }

    private fun good(s: String): Boolean {
        val wc = s.split(' ').size
        if (wc !in 6..60) return false
        if (s.count { it.isLetter() }.toDouble() / s.length < 0.6) return false
        if (s.contains("http", true) || s.contains("www.", true)) return false
        return true
    }

    private fun pick(cands: List<Sent>, n: Int): List<Sent> {
        if (cands.isEmpty() || n <= 0) return emptyList()
        val bySeg = cands.groupBy { it.seg }.toSortedMap().mapValues { e -> e.value.sortedByDescending { it.score }.toMutableList() }
        val chosen = ArrayList<Sent>()
        val chosenTok = ArrayList<Set<String>>()
        var progress = true
        while (chosen.size < n && progress) {
            progress = false
            for (list in bySeg.values) {
                if (chosen.size >= n) break
                while (list.isNotEmpty()) {
                    val c = list.removeAt(0)
                    val tk = tokens(c.text).toSet()
                    if (chosenTok.none { jaccard(it, tk) > 0.55 }) {
                        chosen.add(c); chosenTok.add(tk); progress = true
                        break
                    }
                }
            }
        }
        return chosen.sortedBy { it.ord }
    }

    fun build(pages: List<Pair<Int, List<Block>>>): Draft {
        var title: String? = null
        var titleLvl = 99
        var words = 0
        val headingTerms = HashSet<String>()
        data class Raw(val text: String, val page: Int)
        val raw = ArrayList<Raw>()
        val formulas = LinkedHashMap<String, Int>()

        for ((pi, pair) in pages.withIndex()) {
            val page = pair.first
            for (b in pair.second) {
                when (b.type) {
                    BlockType.HEADING -> {
                        if (pi < 3 && b.level < titleLvl) { title = b.text; titleLvl = b.level }
                        if (title == null) title = b.text
                        tokens(b.text).forEach { headingTerms.add(it) }
                    }
                    BlockType.PARA, BlockType.LIST -> {
                        words += b.text.split(' ').size
                        if (Protector.isFormulaLine(b.text)) {
                            if (formulas.size < 40) formulas.putIfAbsent(b.text.trim(), page)
                        } else {
                            for (s in Protector.sentences(b.text)) {
                                Protector.findFormulas(s).forEach { if (formulas.size < 40) formulas.putIfAbsent(it, page) }
                                if (good(s)) raw.add(Raw(s, page))
                            }
                        }
                    }
                    else -> {}
                }
            }
        }

        val counts = raw.groupingBy { it.text.lowercase() }.eachCount()
        val uniq = LinkedHashMap<String, Raw>()
        for (r in raw) {
            val k = r.text.lowercase()
            if ((counts[k] ?: 0) < 3) uniq.putIfAbsent(k, r)
        }
        val sents = uniq.values.toList()
        val n = sents.size
        val formulaList = formulas.entries.take(15).map { it.key to it.value }
        if (n == 0) {
            return Draft(title, emptyList(), emptyList(), emptyList(), emptyList(), formulaList, emptyList(), false, emptyList(), pages.size, words)
        }

        val tf = HashMap<String, Int>()
        sents.forEach { s -> tokens(s.text).forEach { tf.merge(it, 1, Int::plus) } }
        val k = (pages.size / 5).coerceIn(3, 12)
        val scored = sents.mapIndexed { i, s ->
            val toks = tokens(s.text).distinct()
            var sc = 0.0
            for (t in toks) sc += (tf[t] ?: 0) * (if (t in headingTerms) 1.5 else 1.0)
            sc /= toks.size.coerceAtLeast(1).toDouble().pow(0.6)
            Sent(s.text, s.page, (i * k / n).coerceAtMost(k - 1), i, sc)
        }

        val concepts = tf.entries.filter { it.value >= 2 && it.key.length >= 4 }
            .sortedByDescending { it.value * (if (it.key in headingTerms) 2 else 1) }
            .take(12).map { it.key }

        val nKey = (6 + pages.size / 8).coerceIn(8, 30)
        val keyPoints = pick(scored, nKey)
        val facts = pick(scored.filter { it.text.any { c -> c.isDigit() } && FACT_RE.containsMatchIn(it.text) }, 10)
        val defs = pick(scored.filter { DEF_RE.containsMatchIn(it.text) }, 8)

        val concCands = scored.filter { CONC_RE.containsMatchIn(it.text) }
        val late = concCands.filter { it.seg >= k * 0.6 }
        var fallback = false
        val conclusions = when {
            late.size >= 2 -> pick(late, 6)
            concCands.isNotEmpty() -> pick(concCands, 6)
            else -> { fallback = true; pick(scored.filter { it.seg == k - 1 }, 3) }
        }

        val used = (keyPoints + facts + defs + conclusions).map { it.text }.toSet()
        val simple = pick(scored.filter { it.text !in used }, 2)

        return Draft(title, concepts, keyPoints, facts, defs, formulaList, conclusions, fallback, simple, pages.size, words)
    }
}
