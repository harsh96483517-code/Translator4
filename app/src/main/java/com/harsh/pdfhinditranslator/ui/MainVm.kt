package com.harsh.pdfhinditranslator.ui

import android.app.Application
import android.app.DownloadManager
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.harsh.pdfhinditranslator.App
import com.harsh.pdfhinditranslator.core.Dirs
import com.harsh.pdfhinditranslator.core.TranslateOptions
import com.harsh.pdfhinditranslator.data.AppDb
import com.harsh.pdfhinditranslator.data.DocEntity
import com.harsh.pdfhinditranslator.pdf_import.PdfImporter
import com.harsh.pdfhinditranslator.translation_engine.MlKitProvider
import com.harsh.pdfhinditranslator.worker.JobRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

class MainVm(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext
    val dao = AppDb.get(ctx).dao()
    val prefs = (app as App).prefs
    val docs = dao.docs().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history = dao.history().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val msg = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val importing = MutableStateFlow(false)
    private val importer = PdfImporter(ctx, dao)

    fun doc(id: String) = dao.doc(id)

    fun importUris(uris: List<Uri>, onFirst: ((DocEntity) -> Unit)? = null) {
        viewModelScope.launch {
            importing.value = true
            var first = true
            for (u in uris) {
                when (val r = importer.import(u)) {
                    is PdfImporter.Result.Ok -> {
                        dao.upsert(r.doc)
                        if (first) { first = false; onFirst?.invoke(r.doc) }
                    }
                    is PdfImporter.Result.Fail -> msg.emit("${r.name}: ${r.reason}")
                }
            }
            importing.value = false
        }
    }

    fun translate(docId: String, opts: TranslateOptions) {
        viewModelScope.launch {
            dao.setOptions(docId, opts.toJson())
            dao.setStatus(docId, "QUEUED", null)
            JobRunner.enqueue(ctx, docId, opts)
        }
    }

    fun retry(d: DocEntity) =
        translate(d.id, if (d.optionsJson.isNotEmpty()) TranslateOptions.fromJson(d.optionsJson) else TranslateOptions())

    fun cancel(docId: String) {
        viewModelScope.launch {
            JobRunner.cancel(ctx, docId)
            dao.setStatus(docId, "CANCELLED", null)
        }
    }

    fun rename(id: String, name: String) {
        viewModelScope.launch { if (name.isNotBlank()) dao.rename(id, name.trim()) }
    }

    fun deleteTranslation(d: DocEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            d.translatedPath?.let { File(it).delete() }
            d.summaryPath?.let { File(it).delete() }
            Dirs.wipe(Dirs.work(ctx, d.id))
            dao.clearTranslation(d.id)
        }
    }

    /** Removes the app's imported COPY of a PDF and everything derived from it. Only called after user confirmation. */
    fun removeDoc(d: DocEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            JobRunner.cancel(ctx, d.id)
            File(d.originalPath).delete()
            d.thumbPath?.let { File(it).delete() }
            d.translatedPath?.let { File(it).delete() }
            d.summaryPath?.let { File(it).delete() }
            Dirs.wipe(Dirs.work(ctx, d.id))
            dao.delete(d.id)
        }
    }

    fun exportTo(src: File, dest: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ctx.contentResolver.openOutputStream(dest)?.use { o -> src.inputStream().use { it.copyTo(o) } }
                msg.emit("Exported.")
            } catch (e: Exception) {
                msg.emit("Export failed: ${e.message}")
            }
        }
    }

    fun share(file: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Share PDF").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun clearHistory() { viewModelScope.launch { dao.clearHistory() } }

    /** Deletes leftover checkpoint folders of jobs that are not running. */
    fun clearTemp() {
        viewModelScope.launch(Dispatchers.IO) {
            val running = docs.value.filter { it.status == "RUNNING" || it.status == "QUEUED" || it.status == "OCR_REVIEW" }.map { it.id }.toSet()
            File(ctx.filesDir, "work").listFiles()?.forEach { if (it.name !in running) Dirs.wipe(it) }
            msg.emit("Temporary files cleared.")
        }
    }

    private val repo = (app as App).models
    val modelState = repo.state
    private val indic = (app as App).indic
    val indicState = indic.state
    fun indicDownload() { indic.download() }
    fun indicImport(uri: Uri) { indic.importFrom(uri) }
    fun indicCancel() { indic.cancel() }
    fun indicDelete() { indic.uninstall() }

    fun downloadModel() { repo.startDownload() }
    fun refreshModel() { repo.refreshAsync() }

    /** ML Kit cannot abort its download: this only stops waiting, and the UI says so. */
    fun cancelModelDownload() { repo.cancel() }

    suspend fun storage(): Pair<Long, Long> = withContext(Dispatchers.IO) { Dirs.used(ctx) to Dirs.free(ctx) }
}
