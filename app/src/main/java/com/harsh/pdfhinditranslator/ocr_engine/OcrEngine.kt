package com.harsh.pdfhinditranslator.ocr_engine

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.harsh.pdfhinditranslator.core.Block
import com.harsh.pdfhinditranslator.core.BlockType
import com.harsh.pdfhinditranslator.core.Patterns
import kotlinx.coroutines.tasks.await

/** On-device English OCR (ML Kit, bundled Latin model). */
class OcrEngine {
    private val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognize(bmp: Bitmap): List<Block> {
        val t = rec.process(InputImage.fromBitmap(bmp, 0)).await()
        val blocks = t.textBlocks.filter { it.boundingBox != null && it.text.isNotBlank() }
        if (blocks.isEmpty()) return emptyList()

        val w = bmp.width
        val left = blocks.filter { it.boundingBox!!.right < w * 0.56 }
        val right = blocks.filter { it.boundingBox!!.left > w * 0.44 }
        val twoCol = left.size >= 2 && right.size >= 2 && left.size + right.size >= blocks.size * 0.8
        val ordered = if (twoCol) {
            val rest = blocks.filter { it !in left && it !in right }
            val colTop = (left + right).minOf { it.boundingBox!!.top }
            rest.filter { it.boundingBox!!.top <= colTop }.sortedBy { it.boundingBox!!.top } +
                left.sortedBy { it.boundingBox!!.top } + right.sortedBy { it.boundingBox!!.top } +
                rest.filter { it.boundingBox!!.top > colTop }.sortedBy { it.boundingBox!!.top }
        } else {
            blocks.sortedWith(compareBy({ it.boundingBox!!.top }, { it.boundingBox!!.left }))
        }

        val heights = ordered.flatMap { b -> b.lines.mapNotNull { it.boundingBox?.height() } }.sorted()
        val median = if (heights.isEmpty()) 20 else heights[heights.size / 2]

        return ordered.map { b ->
            val text = b.lines.joinToString(" ") { it.text }.trim()
            val avgH = b.lines.mapNotNull { it.boundingBox?.height() }.let { if (it.isEmpty()) median.toDouble() else it.average() }
            val m = Patterns.LIST.matchEntire(text)
            when {
                avgH > median * 1.3 && text.length < 140 -> Block(BlockType.HEADING, text, level = 2)
                m != null -> Block(BlockType.LIST, m.groupValues[2].trim(), marker = m.groupValues[1])
                else -> Block(BlockType.PARA, text)
            }
        }
    }

    fun close() { try { rec.close() } catch (_: Exception) { } }
}
