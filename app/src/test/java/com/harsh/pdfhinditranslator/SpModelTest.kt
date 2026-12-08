package com.harsh.pdfhinditranslator

import com.harsh.pdfhinditranslator.translation_engine.IndicText
import com.harsh.pdfhinditranslator.translation_engine.SpModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpModelTest {
    private fun v(n: Int): ByteArray {
        val o = ArrayList<Byte>()
        var x = n
        while (x >= 0x80) { o.add(((x and 0x7f) or 0x80).toByte()); x = x ushr 7 }
        o.add(x.toByte())
        return o.toByteArray()
    }
    private fun lenDelim(field: Int, payload: ByteArray) = v((field shl 3) or 2) + v(payload.size) + payload
    private fun piece(p: String, score: Float, type: Int = 1): ByteArray {
        val bits = java.lang.Float.floatToIntBits(score)
        val f = byteArrayOf(bits.toByte(), (bits shr 8).toByte(), (bits shr 16).toByte(), (bits shr 24).toByte())
        val inner = lenDelim(1, p.toByteArray()) + v((2 shl 3) or 5) + f + v((3 shl 3) or 0) + v(type)
        return lenDelim(1, inner)
    }
    private fun trainer(modelType: Int) = lenDelim(2, v((3 shl 3) or 0) + v(modelType))

    @Test fun unigram_prefersBestScoringSegmentation() {
        var b = piece("<unk>", 0f, 2)
        b += piece("▁hello", -1f)
        b += piece("▁world", -1f)
        for (c in "▁helowrd") b += piece(c.toString(), -5f)
        b += trainer(1)
        val m = SpModel.parse(b)
        assertEquals(1, m.modelType)
        assertEquals(listOf("▁hello", "▁world"), m.encode("hello  world"))
    }

    @Test fun bpe_mergesByHighestScore() {
        var b = piece("<unk>", 0f, 2)
        b += piece("▁h", -1f)
        b += piece("▁he", -2f)
        b += piece("▁hel", -3f)
        b += piece("▁hell", -4f)
        b += piece("▁hello", -5f)
        for (c in "▁helo") b += piece(c.toString(), -100f)
        b += trainer(2)
        val m = SpModel.parse(b)
        assertEquals(2, m.modelType)
        assertEquals(listOf("▁hello"), m.encode("hello"))
    }

    @Test fun unknownCharacterDoesNotCrash() {
        var b = piece("<unk>", 0f, 2) + piece("▁a", -1f) + piece("▁", -2f) + trainer(1)
        val out = SpModel.parse(b).encode("a zzz")
        assertTrue(out.isNotEmpty())
        assertEquals("▁a", out.first())
    }

    @Test fun indicTextCleansPunctuationAndSpaces() {
        assertEquals("\"Hi\" - it's fine...", IndicText.preprocess("“Hi”  —   it’s fine…"))
        assertEquals("नमस्ते, दुनिया।", IndicText.detokenize(listOf("▁नमस्ते", "▁", ",", "▁दुनिया", "▁।")))
    }
}
