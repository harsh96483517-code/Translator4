package com.harsh.pdfhinditranslator.core

import android.content.Context
import java.io.File

object Dirs {
    private fun sub(ctx: Context, n: String) = File(ctx.filesDir, n).also { it.mkdirs() }
    fun original(ctx: Context) = sub(ctx, "Original")
    fun translated(ctx: Context) = sub(ctx, "Translated")
    fun summary(ctx: Context) = sub(ctx, "Summary")
    fun thumbs(ctx: Context) = sub(ctx, "thumbs")
    fun work(ctx: Context, docId: String) = sub(ctx, "work/$docId")
    fun free(ctx: Context): Long = ctx.filesDir.usableSpace
    fun used(ctx: Context): Long = ctx.filesDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    fun wipe(f: File) { try { f.deleteRecursively() } catch (_: Exception) { } }
    fun safeName(n: String): String =
        n.removeSuffix(".pdf").removeSuffix(".PDF").replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").trim().ifEmpty { "document" }.take(80)
}
