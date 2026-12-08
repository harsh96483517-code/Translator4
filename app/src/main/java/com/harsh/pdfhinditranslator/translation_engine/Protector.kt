package com.harsh.pdfhinditranslator.translation_engine

/** Decides what must NOT be translated (URLs, e-mails, formulas) and splits text into sentences. */
object Protector {
    data class Seg(val text: String, val translate: Boolean)

    private val URL_RE = Regex("""(https?://\S+|www\.\S+|[\w.+-]+@[\w-]+\.[\w.-]+)""")
    private const val MATH_CHARS = "=≈≠≤≥±×÷∑∫√∞π∂Δ^∝∈∀∃→"
    private val TOKEN = Regex("""\S+""")
    private val NEIGHBOR = Regex("""^[\w()\[\]{}.,^'/\-+*]{1,14}$""")
    private val SENT_SPLIT = Regex("(?<=[.!?])\\s+(?=[\"“(\\[A-Z0-9])")
    private val FORMULA_IN_TEXT = Regex("""\b[A-Za-z][A-Za-z0-9_]{0,6}(?:\([A-Za-z0-9, ]{1,8}\))?\s*=\s*[^=,;]{1,40}[A-Za-z0-9)\]]""")

    fun isDevanagari(c: Char) = c in '\u0900'..'\u097F'

    /** True when the text is English-like and should go to the translator. */
    fun needsTranslation(t: String): Boolean {
        var latin = 0
        var dev = 0
        for (c in t) {
            if (c in 'A'..'Z' || c in 'a'..'z') latin++ else if (isDevanagari(c)) dev++
        }
        return latin >= 2 && dev < latin
    }

    private fun isMathy(tok: String): Boolean =
        tok.any { it in MATH_CHARS } || (tok.length == 1 && tok[0] in "+-*/<>")

    private fun neighborOk(tok: String): Boolean {
        if (!NEIGHBOR.matches(tok)) return false
        if (tok.length >= 2 && tok.all { it.isLowerCase() }) return false
        return tok.length == 1 || tok.any { it.isDigit() || it in "()^_[]{}" } || isMathy(tok) || tok.all { it.isUpperCase() }
    }

    fun split(text: String): List<Seg> {
        val out = ArrayList<Seg>()
        var last = 0
        for (m in URL_RE.findAll(text)) {
            if (m.range.first > last) addMath(text.substring(last, m.range.first), out)
            out.add(Seg(m.value, false))
            last = m.range.last + 1
        }
        if (last < text.length) addMath(text.substring(last), out)
        return out
    }

    private fun addMath(s: String, out: MutableList<Seg>) {
        val toks = TOKEN.findAll(s).toList()
        if (toks.isEmpty()) { out.add(Seg(s, false)); return }
        val prot = BooleanArray(toks.size)
        for (i in toks.indices) {
            if (isMathy(toks[i].value)) {
                prot[i] = true
                if (i > 0 && neighborOk(toks[i - 1].value)) prot[i - 1] = true
                if (i < toks.size - 1 && neighborOk(toks[i + 1].value)) prot[i + 1] = true
            }
        }
        var pos = 0
        var i = 0
        while (i < toks.size) {
            var j = i
            while (j < toks.size && prot[j] == prot[i]) j++
            val a = toks[i].range.first
            val b = toks[j - 1].range.last + 1
            if (a > pos) out.add(Seg(s.substring(pos, a), false))
            out.add(Seg(s.substring(a, b), !prot[i]))
            pos = b
            i = j
        }
        if (pos < s.length) out.add(Seg(s.substring(pos), false))
    }

    /** A short line that is mostly a formula (kept as-is, used by the summary). */
    fun isFormulaLine(t: String): Boolean {
        val s = t.trim()
        if (s.length < 3 || s.length > 120) return false
        if (s.none { it in MATH_CHARS }) return false
        return Regex("[A-Za-z]{4,}").findAll(s).count() <= 3
    }

    fun findFormulas(sentence: String): List<String> =
        FORMULA_IN_TEXT.findAll(sentence).map { it.value.trim() }.filter { it.length in 4..60 }.toList()

    fun sentences(t: String, maxLen: Int = 1200): List<String> =
        t.split(SENT_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { hardSplit(it, maxLen) }

    fun hardSplit(s: String, max: Int): List<String> {
        if (s.length <= max) return listOf(s)
        val out = ArrayList<String>()
        var rest = s
        while (rest.length > max) {
            var cut = rest.lastIndexOf(' ', max)
            if (cut < max / 2) cut = max
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
