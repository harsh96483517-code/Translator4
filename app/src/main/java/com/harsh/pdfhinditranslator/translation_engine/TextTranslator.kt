package com.harsh.pdfhinditranslator.translation_engine

import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.core.Quality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Wraps a provider with sentence chunking, formula/URL protection, retries and a small cache. */
class TextTranslator(private val provider: TranslationProvider, quality: Quality) {
    private val memo = HashMap<String, String>()
    private val maxChunk = if (provider.sentenceLevel) 0 else when (quality) {
        Quality.FAST -> 1500
        Quality.BALANCED -> 700
        Quality.BEST -> 0 // sentence by sentence
    }

    suspend fun translate(text: String): String {
        val t = text.trim()
        if (t.isEmpty() || !Protector.needsTranslation(t)) return text
        memo[t]?.let { return it }
        val sb = StringBuilder()
        for (seg in Protector.split(t)) {
            if (!seg.translate || !Protector.needsTranslation(seg.text)) {
                sb.append(seg.text)
                continue
            }
            val lead = seg.text.takeWhile { it.isWhitespace() }
            val trail = seg.text.takeLastWhile { it.isWhitespace() }
            sb.append(lead).append(chunked(seg.text.trim())).append(trail)
        }
        val r = sb.toString()
        if (memo.size < 4000) memo[t] = r
        return r
    }

    suspend fun translateBlock(b: Block, includeEnglish: Boolean): Block = when (b.type) {
        BlockType.HEADING, BlockType.PARA, BlockType.LIST ->
            b.copy(text = translate(b.text), original = if (includeEnglish && Protector.needsTranslation(b.text)) b.text else "")
        BlockType.TABLE -> b.copy(rows = b.rows.map { r -> r.map { translate(it) } })
        BlockType.NOTICE -> b
    }

    private suspend fun chunked(s: String): String {
        val sents = Protector.sentences(s, if (provider.sentenceLevel) 350 else 1200)
        if (maxChunk == 0) return sents.map { one(it) }.joinToString(" ")
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (x in sents) {
            if (cur.isNotEmpty() && cur.length + x.length + 1 > maxChunk) {
                out.add(one(cur.toString()))
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(x)
        }
        if (cur.isNotEmpty()) out.add(one(cur.toString()))
        return out.joinToString(" ")
    }

    private suspend fun one(s: String): String {
        var last: Exception? = null
        for (attempt in 0 until 3) {
            try {
                val r = provider.translate(s).trim()
                if (r.isEmpty()) throw IllegalStateException("Empty translation returned")
                return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                delay(400L * (attempt + 1))
            }
        }
        throw IllegalStateException("Translation failed: ${last?.message ?: "unknown error"}")
    }
}
