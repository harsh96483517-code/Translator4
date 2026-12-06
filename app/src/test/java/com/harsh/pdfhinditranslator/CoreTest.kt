package com.harsh.pdfhinditranslator

import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.core.PageRange
import com.harsh.pdfhinditranslator.summary_engine.Summarizer
import com.harsh.pdfhinditranslator.translation_engine.Protector
import org.junit.Assert.*
import org.junit.Test

class CoreTest {
    @Test fun pageRangeParsesListsAndRanges() {
        assertEquals(listOf(1, 2, 3, 8, 10, 11), PageRange.parse("1-3, 8, 10-11", 20))
    }

    @Test fun pageRangeRejectsOutOfBounds() {
        try { PageRange.parse("5-30", 20); fail("expected exception") } catch (e: IllegalArgumentException) { }
    }

    @Test fun urlsAndFormulasAreNotTranslated() {
        val segs = Protector.split("Visit https://example.com for details where E = mc^2 holds.")
        val protectedText = segs.filter { !it.translate }.joinToString("|") { it.text }
        assertTrue(protectedText.contains("https://example.com"))
        assertTrue(protectedText.contains("E = mc^2"))
    }

    @Test fun hindiTextIsNotSentToTranslator() {
        assertFalse(Protector.needsTranslation("यह एक हिंदी वाक्य है"))
        assertTrue(Protector.needsTranslation("This is an English sentence."))
    }

    @Test fun summaryOnlySelectsRealSentences() {
        val text = "Photosynthesis is the process by which plants convert light into chemical energy. " +
            "Chlorophyll absorbs sunlight and drives the reactions inside the chloroplast of every plant cell. " +
            "In 2020 researchers measured a 12 percent increase in the rate of photosynthesis under higher carbon dioxide levels. " +
            "Therefore plants play a central role in maintaining oxygen levels in the atmosphere of the planet."
        val pages = listOf(
            1 to listOf(Block(BlockType.HEADING, "Photosynthesis", level = 1), Block(BlockType.PARA, text)),
            2 to listOf(Block(BlockType.PARA, text.replace("Photosynthesis", "Plant energy")))
        )
        val d = Summarizer.build(pages)
        val all = pages.flatMap { it.second }.joinToString(" ") { it.text }
        (d.keyPoints + d.facts + d.defs + d.conclusions).forEach { assertTrue(all.contains(it.text)) }
        assertTrue(d.defs.isNotEmpty())
        assertTrue(d.facts.isNotEmpty())
    }
}
