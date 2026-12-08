package com.harsh.pdfhinditranslator.translation_engine

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

sealed class IndicState {
    object Checking : IndicState()
    object NotInstalled : IndicState()
    /** Real byte counts: we do the download/copy ourselves, so progress is genuine. */
    data class Working(val label: String, val done: Long, val total: Long) : IndicState()
    data class Installed(val bytes: Long) : IndicState()
    data class Failed(val message: String) : IndicState()
}

/** Downloads (with resume) or imports the IndicTrans2 en→indic INT8 ONNX bundle into app-private storage. */
class IndicModelManager(private val ctx: Context, private val scope: CoroutineScope) {
    companion object {
        const val REPO = "remiai3/TRANSLATION_MODELS"
        const val DIR = "indictrans2-en-indic-dist-200M-ONNX-int8"
        private val REQUIRED = setOf("encoder_model.onnx", "decoder_model.onnx", "dict.SRC.json", "dict.TGT.json", "model.SRC")
        private fun wanted(n: String) = n in REQUIRED || n == "config.json" || n.endsWith(".data")
    }

    val dir: File get() = File(ctx.filesDir, "models/indictrans2").also { it.mkdirs() }
    private val _state = MutableStateFlow<IndicState>(IndicState.Checking)
    val state: StateFlow<IndicState> = _state.asStateFlow()
    private var job: Job? = null
    private fun busy() = job?.isActive == true

    private fun manifest() = File(dir, "installed.json")

    /** Installed = every file of the manifest exists with the recorded size and all required files are listed. */
    fun isInstalled(): Boolean = try {
        val m = manifest()
        if (!m.exists()) false else {
            val j = JSONObject(m.readText())
            val names = j.keys().asSequence().toList()
            REQUIRED.all { it in names } && names.all { File(dir, it).let { f -> f.exists() && f.length() == j.getLong(it) } }
        }
    } catch (e: Exception) {
        Log.w("IndicModel", "manifest check failed", e)
        false
    }

    private fun installedBytes(): Long = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sumOf { it.length() } ?: 0L

    fun refresh() {
        if (busy()) return
        _state.value = if (isInstalled()) IndicState.Installed(installedBytes()) else IndicState.NotInstalled
    }

    fun refreshAsync(): Job = scope.launch(Dispatchers.IO) { refresh() }

    fun download(): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch(Dispatchers.IO) { guarded { doDownload() } }.also { job = it }
    }

    fun importFrom(treeUri: Uri): Job {
        job?.takeIf { it.isActive }?.let { return it }
        return scope.launch(Dispatchers.IO) { guarded { doImport(treeUri) } }.also { job = it }
    }

    /** Real cancel: we own the HTTP stream. Partial files are kept so the download can resume. */
    fun cancel(): Boolean {
        val j = job
        if (j == null || !j.isActive) return false
        j.cancel()
        return true
    }

    fun uninstall() {
        if (busy()) return
        dir.deleteRecursively()
        _state.value = IndicState.NotInstalled
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            _state.value = IndicState.NotInstalled
            throw e
        } catch (e: UnknownHostException) {
            Log.w("IndicModel", "no network", e)
            _state.value = IndicState.Failed("No internet connection (could not reach huggingface.co). Connect and try again; partial files are kept.")
        } catch (e: Exception) {
            Log.w("IndicModel", "install failed", e)
            _state.value = IndicState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun check(total: Long) {
        val need = total + total / 10 + 50L * 1024 * 1024
        val free = dir.usableSpace
        if (free < need) {
            throw IOException("Not enough storage: about ${need / 1048576} MB needed, ${free / 1048576} MB free.")
        }
    }

    private fun writeManifest(files: List<Pair<String, Long>>) {
        val j = JSONObject()
        files.forEach { j.put(it.first, it.second) }
        manifest().writeText(j.toString())
    }

    // ---------------- download ----------------

    private fun listRemote(): List<Pair<String, Long>> {
        val c = URL("https://huggingface.co/api/models/$REPO/tree/main/$DIR").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20000
            c.readTimeout = 30000
            if (c.responseCode != 200) throw IOException("Could not list model files (HTTP ${c.responseCode}).")
            val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
            val out = ArrayList<Pair<String, Long>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("type") != "file") continue
                val name = o.getString("path").substringAfterLast('/')
                if (wanted(name)) out.add(name to o.getLong("size"))
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    private suspend fun doDownload() = withContext(Dispatchers.IO) {
        _state.value = IndicState.Working("Checking file list…", 0, 0)
        val files = listRemote()
        val missing = REQUIRED.filter { r -> files.none { it.first == r } }
        if (missing.isNotEmpty()) throw IOException("The model repository no longer has: ${missing.joinToString()}. Use \"Import from folder\" instead.")
        val total = files.sumOf { it.second }
        check(total)
        var done = 0L
        for ((name, size) in files) {
            ensureActive()
            val target = File(dir, name)
            if (target.exists() && target.length() == size) { done += size; continue }
            val base = done
            fetch("https://huggingface.co/$REPO/resolve/main/$DIR/$name", File(dir, "$name.part"), size) { n ->
                _state.value = IndicState.Working("Downloading $name", base + n, total)
            }
            if (!File(dir, "$name.part").renameTo(target)) throw IOException("Could not finalize $name")
            done += size
        }
        writeManifest(files)
        _state.value = IndicState.Installed(total)
    }

    private suspend fun fetch(url: String, part: File, size: Long, onBytes: (Long) -> Unit) = withContext(Dispatchers.IO) {
        var have = if (part.exists()) part.length() else 0L
        if (have > size) { part.delete(); have = 0L }
        if (have == size) { onBytes(have); return@withContext }
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20000
            c.readTimeout = 30000
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            if (code == 200 && have > 0) { part.delete(); have = 0L }
            else if (code != 200 && code != 206) throw IOException("HTTP $code while downloading ${part.name.removeSuffix(".part")}")
            c.inputStream.use { ins ->
                FileOutputStream(part, have > 0).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var got = have
                    var last = 0L
                    while (true) {
                        ensureActive()
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - last > 300) { last = now; onBytes(got) }
                    }
                    onBytes(got)
                }
            }
            if (part.length() != size) throw IOException("Incomplete download of ${part.name.removeSuffix(".part")}: ${part.length()} of $size bytes. Try again to resume.")
        } finally {
            c.disconnect()
        }
    }

    // ---------------- import from a folder the user picked ----------------

    private suspend fun doImport(treeUri: Uri) = withContext(Dispatchers.IO) {
        _state.value = IndicState.Working("Scanning folder…", 0, 0)
        val root = DocumentFile.fromTreeUri(ctx, treeUri) ?: throw IOException("Could not open the selected folder.")
        val found = HashMap<String, DocumentFile>()
        fun scan(d: DocumentFile, depth: Int) {
            for (f in d.listFiles()) {
                val n = f.name ?: continue
                if (f.isDirectory) { if (depth < 2) scan(f, depth + 1) }
                else if (wanted(n)) found.putIfAbsent(n, f)
            }
        }
        scan(root, 0)
        val missing = REQUIRED.filter { it !in found }
        if (missing.isNotEmpty()) throw IOException("The folder is missing: ${missing.joinToString()}")
        val total = found.values.sumOf { it.length() }
        check(total)
        var done = 0L
        val listed = ArrayList<Pair<String, Long>>()
        for ((name, doc) in found) {
            ensureActive()
            val part = File(dir, "$name.part")
            val base = done
            val ins = ctx.contentResolver.openInputStream(doc.uri) ?: throw IOException("Could not read $name")
            ins.use { i ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var got = 0L
                    var last = 0L
                    while (true) {
                        ensureActive()
                        val n = i.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - last > 300) { last = now; _state.value = IndicState.Working("Copying $name", base + got, total) }
                    }
                }
            }
            val target = File(dir, name)
            target.delete()
            if (!part.renameTo(target)) throw IOException("Could not finalize $name")
            done += target.length()
            listed.add(name to target.length())
        }
        writeManifest(listed)
        _state.value = IndicState.Installed(done)
    }
}

class IndicTrans2Provider(private val mgr: IndicModelManager) : TranslationProvider {
    override val name = "IndicTrans2 (on-device ONNX)"
    override val isOnline = false
    override val sentenceLevel = true
    private var engine: IndicEngine? = null

    private fun unavailable(msg: String, tech: String) =
        ModelUnavailableException(ModelError(ModelErrorKind.UNKNOWN, msg, tech, false))

    override suspend fun prepare() {
        if (!mgr.isInstalled()) {
            throw unavailable("The IndicTrans2 model is not installed. Open Settings → IndicTrans2 and download or import it.", "indic: not installed")
        }
        engine = withContext(Dispatchers.Default) {
            try {
                IndicEngine(mgr.dir)
            } catch (e: Throwable) {
                Log.w("IndicModel", "engine load failed", e)
                throw unavailable("IndicTrans2 could not be loaded: ${e.message ?: e.javaClass.simpleName}", e.toString())
            }
        }
    }

    override suspend fun translate(text: String): String {
        val e = engine ?: throw IllegalStateException("IndicTrans2 is not prepared")
        return withContext(Dispatchers.Default) { e.translate(text) }
    }

    override fun close() { engine?.close(); engine = null }
}
