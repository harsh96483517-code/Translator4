package com.harsh.pdfhinditranslator.translation_engine

import java.text.Normalizer

/**
 * Minimal SentencePiece reader/encoder (unigram + BPE) working directly on the model.SRC protobuf,
 * so no native library is needed. Pure Kotlin, unit-tested.
 */
class SpModel(
    private val pieces: List<String>,
    private val scores: FloatArray,
    private val types: IntArray,
    val modelType: Int // 1 = unigram, 2 = BPE
) {
    private val index = HashMap<String, Int>()
    private val maxLen: Int

    init {
        var m = 1
        for ((i, p) in pieces.withIndex()) {
            if (types[i] == 1 || types[i] == 4) { // NORMAL or USER_DEFINED
                index.putIfAbsent(p, i)
                m = maxOf(m, p.codePointCount(0, p.length))
            }
        }
        maxLen = m
    }

    /** Returns the sentence pieces (with the leading "▁" markers) for [text]. */
    fun encode(text: String): List<String> {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(Regex("\\s+"), " ").trim()
        if (norm.isEmpty()) return emptyList()
        val prepared = "▁" + norm.replace(' ', '▁')
        return if (modelType == 2) bpe(prepared) else unigram(prepared)
    }

    private fun unigram(text: String): List<String> {
        val cps = text.codePoints().toArray()
        val n = cps.size
        val best = DoubleArray(n + 1) { -1e18 }
        val from = IntArray(n + 1) { -1 }
        best[0] = 0.0
        val unkScore = (scores.minOrNull() ?: -10f) - 10.0
        for (i in 0 until n) {
            if (best[i] <= -1e17) continue
            var found = false
            for (l in 1..minOf(maxLen, n - i)) {
                val id = index[String(cps, i, l)] ?: continue
                found = true
                val v = best[i] + scores[id]
                if (v > best[i + l]) { best[i + l] = v; from[i + l] = i }
            }
            if (!found) {
                val v = best[i] + unkScore
                if (v > best[i + 1]) { best[i + 1] = v; from[i + 1] = i }
            }
        }
        val out = ArrayList<String>()
        var e = n
        while (e > 0) {
            val s = from[e]
            if (s < 0) break
            out.add(String(cps, s, e - s))
            e = s
        }
        out.reverse()
        return out
    }

    private fun bpe(text: String): List<String> {
        val sym = ArrayList<String>()
        text.codePoints().forEach { sym.add(String(Character.toChars(it))) }
        while (sym.size > 1) {
            var bi = -1
            var bs = -Float.MAX_VALUE
            for (i in 0 until sym.size - 1) {
                val id = index[sym[i] + sym[i + 1]] ?: continue
                if (scores[id] > bs) { bs = scores[id]; bi = i }
            }
            if (bi < 0) break
            sym[bi] = sym[bi] + sym[bi + 1]
            sym.removeAt(bi + 1)
        }
        return sym
    }

    private class Reader(val b: ByteArray) {
        var pos = 0
        fun hasMore() = pos < b.size
        fun varint(): Long {
            var r = 0L
            var shift = 0
            while (true) {
                val x = b[pos++].toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
        }
        fun bytes(): ByteArray {
            val n = varint().toInt()
            val r = b.copyOfRange(pos, pos + n)
            pos += n
            return r
        }
        fun fixed32(): Float {
            val bits = (b[pos].toInt() and 0xff) or ((b[pos + 1].toInt() and 0xff) shl 8) or
                ((b[pos + 2].toInt() and 0xff) shl 16) or ((b[pos + 3].toInt() and 0xff) shl 24)
            pos += 4
            return Float.fromBits(bits)
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> { val n = varint().toInt(); pos += n }
                5 -> pos += 4
                else -> throw IllegalArgumentException("Unsupported protobuf wire type $wire")
            }
        }
    }

    companion object {
        fun parse(bytes: ByteArray): SpModel {
            val ps = ArrayList<String>()
            val sc = ArrayList<Float>()
            val ty = ArrayList<Int>()
            var modelType = 1
            val r = Reader(bytes)
            while (r.hasMore()) {
                val tag = r.varint().toInt()
                val field = tag ushr 3
                val wire = tag and 7
                if (field == 1 && wire == 2) {
                    val ir = Reader(r.bytes())
                    var piece = ""
                    var score = 0f
                    var type = 1
                    while (ir.hasMore()) {
                        val t = ir.varint().toInt()
                        val f = t ushr 3
                        val w = t and 7
                        when {
                            f == 1 && w == 2 -> piece = String(ir.bytes(), Charsets.UTF_8)
                            f == 2 && w == 5 -> score = ir.fixed32()
                            f == 3 && w == 0 -> type = ir.varint().toInt()
                            else -> ir.skip(w)
                        }
                    }
                    ps.add(piece); sc.add(score); ty.add(type)
                } else if (field == 2 && wire == 2) {
                    val tr = Reader(r.bytes())
                    while (tr.hasMore()) {
                        val t = tr.varint().toInt()
                        val f = t ushr 3
                        val w = t and 7
                        if (f == 3 && w == 0) modelType = tr.varint().toInt() else tr.skip(w)
                    }
                } else {
                    r.skip(wire)
                }
            }
            require(ps.isNotEmpty()) { "model.SRC contains no pieces (not a SentencePiece model?)" }
            return SpModel(ps, sc.toFloatArray(), ty.toIntArray(), modelType)
        }
    }
}

/** Light text preparation/cleanup around the IndicTrans2 model (English source, Hindi target). */
object IndicText {
    fun preprocess(text: String): String =
        text.replace('“', '"').replace('”', '"').replace('‘', '\'').replace('’', '\'')
            .replace('–', '-').replace('—', '-').replace("…", "...")
            .replace(Regex("\\s+"), " ").trim()

    fun detokenize(tokens: List<String>): String {
        val sb = StringBuilder()
        for (t in tokens) sb.append(t)
        return sb.toString().replace('▁', ' ').replace(Regex("\\s+"), " ").trim()
            .replace(" ।", "।").replace(" ,", ",").replace(" .", ".").replace(" ?", "?").replace(" !", "!")
    }
}
