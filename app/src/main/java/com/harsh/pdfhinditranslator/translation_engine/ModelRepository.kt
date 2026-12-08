package com.harsh.pdfhinditranslator.translation_engine

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class ModelErrorKind {
    NO_INTERNET, PLAY_SERVICES_UNAVAILABLE, PLAY_SERVICES_OUTDATED, DOWNLOAD_FAILED, TIMEOUT, INSUFFICIENT_STORAGE, UNKNOWN
}

/** [message] is for the user; [technical] keeps the original exception chain for diagnostics. */
data class ModelError(val kind: ModelErrorKind, val message: String, val technical: String, val retryable: Boolean)

enum class PlayServicesStatus { OK, UNAVAILABLE, OUTDATED }

class ModelBackendException(val code: Int?, message: String?, cause: Throwable? = null) : Exception(message, cause)

class ModelUnavailableException(val error: ModelError) : Exception(error.message)

/** Everything the repository needs from the outside world (ML Kit, connectivity, storage). Fakeable in tests. */
interface ModelBackend {
    /** Authoritative status (RemoteModelManager). */
    suspend fun isDownloaded(): Boolean
    /** Starts/attaches to ML Kit's download and suspends until ML Kit reports completion. Not truly cancellable. */
    suspend fun download()
    fun isOnline(): Boolean
    fun freeBytes(): Long
    fun playServices(): PlayServicesStatus
    /** Raw Play services check result for diagnostics (e.g. "code=0 SUCCESS"). */
    fun playServicesDetail(): String = ""
}

/** Survives process death: when a download was last requested (0 = none pending). */
interface ModelStore { var pendingSince: Long }

sealed class ModelState {
    enum class Phase { PREPARING, VERIFYING }

    object Checking : ModelState()
    object Missing : ModelState()
    data class Downloading(
        val phase: Phase, val attempt: Int, val maxAttempts: Int, val startedAt: Long, val retryNote: String? = null
    ) : ModelState()
    object Ready : ModelState()
    /** A download was requested before the app was killed and the model is still not there; it may still be running inside Google Play services. */
    object Interrupted : ModelState()
    /** We stopped WAITING. ML Kit offers no way to abort its download, so it may still finish. */
    object Cancelled : ModelState()
    data class Failed(val error: ModelError) : ModelState()
}

/**
 * Single owner of the Hindi model lifecycle. RemoteModelManager (via [ModelBackend.isDownloaded]) is the only
 * source of truth for "downloaded"; everything else here is bookkeeping around it.
 */
class ModelRepository(
    private val backend: ModelBackend,
    private val store: ModelStore,
    private val scope: CoroutineScope,
    private val cfg: Config = Config(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String, Throwable?) -> Unit = { _, _ -> }
) {
    data class Config(
        val attemptTimeoutMs: Long = 6 * 60_000L,
        val maxAttempts: Int = 3,
        val backoffBaseMs: Long = 2_000L,
        val backoffMaxMs: Long = 30_000L,
        /** Generic safety margin (NOT the model size, which ML Kit does not expose). */
        val minFreeBytes: Long = 150L * 1024 * 1024,
        val recoveryWindowMs: Long = 30 * 60_000L
    )

    private val _state = MutableStateFlow<ModelState>(ModelState.Checking)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    private val lock = Any()
    private var job: Job? = null
    @Volatile private var generation = 0

    private fun active() = job?.isActive == true

    /** Guard against stale coroutines overwriting a newer UI state. */
    private fun set(g: Int, s: ModelState) { if (g == generation) _state.value = s }

    private sealed class Checked {
        object Yes : Checked()
        object No : Checked()
        data class Err(val error: ModelError) : Checked()
    }

    private suspend fun checkDownloaded(): Checked = try {
        if (backend.isDownloaded()) Checked.Yes else Checked.No
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("RemoteModelManager.isModelDownloaded failed", e)
        Checked.Err(classify(e, backend.isOnline()))
    }

    private suspend fun quietDownloaded(): Boolean = try {
        backend.isDownloaded()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("Re-check of model status failed", e)
        false
    }

    private fun recentPending() = store.pendingSince > 0 && clock() - store.pendingSince < cfg.recoveryWindowMs

    /** Reconciles UI state with RemoteModelManager. Never overrides an active download. */
    suspend fun refresh() {
        if (active()) return
        val g = generation
        var has = false
        var failure: Exception? = null
        try {
            has = backend.isDownloaded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
            log("refresh: isModelDownloaded failed", e)
        }
        if (active() || g != generation) return
        if (failure != null) {
            val cur = _state.value
            if (cur == ModelState.Checking || cur == ModelState.Ready || cur == ModelState.Missing) {
                _state.value = ModelState.Failed(classify(failure, backend.isOnline()))
            }
            return
        }
        if (has) {
            store.pendingSince = 0
            _state.value = ModelState.Ready
        } else {
            val cur = _state.value
            if (cur == ModelState.Ready || cur == ModelState.Checking) {
                _state.value = if (recentPending()) ModelState.Interrupted else ModelState.Missing
            }
        }
    }

    fun refreshAsync(): Job = scope.launch { refresh() }

    /** Starts a download, or returns the job that is already running. Never creates two jobs. */
    fun startDownload(): Job = synchronized(lock) {
        val running = job
        if (running != null && running.isActive) {
            running
        } else {
            val g = ++generation
            scope.launch { runDownload(g) }.also { job = it }
        }
    }

    /** For the translation pipeline: returns the final state once the model is ready or the attempt failed. */
    suspend fun ensureReady(): ModelState {
        refresh()
        if (_state.value == ModelState.Ready) return ModelState.Ready
        startDownload().join() // join never cancels the download job, even if the caller is cancelled
        return _state.value
    }

    /**
     * Stops WAITING for ML Kit. ML Kit has no cancel API, so the underlying download may still complete;
     * the state says so explicitly and [refresh] will pick up the result later.
     */
    fun cancel(): Boolean = synchronized(lock) {
        val j = job
        if (j == null || !j.isActive) {
            false
        } else {
            generation++ // invalidate everything the cancelled run might still try to publish
            j.cancel()
            _state.value = ModelState.Cancelled
            true
        }
    }

    private fun ready(g: Int) {
        store.pendingSince = 0
        set(g, ModelState.Ready)
    }

    private fun fail(g: Int, err: ModelError) {
        log("Model preparation failed: ${err.kind}: ${err.technical}", null)
        if (err.kind != ModelErrorKind.TIMEOUT) store.pendingSince = 0 // after a timeout ML Kit may still be working
        set(g, ModelState.Failed(err))
    }

    private fun preflight(): ModelError? {
        when (backend.playServices()) {
            PlayServicesStatus.UNAVAILABLE -> return err(ModelErrorKind.PLAY_SERVICES_UNAVAILABLE, "preflight: Play services check failed (${backend.playServicesDetail()})")
            PlayServicesStatus.OUTDATED -> return err(ModelErrorKind.PLAY_SERVICES_OUTDATED, "preflight: Play services update required (${backend.playServicesDetail()})")
            PlayServicesStatus.OK -> Unit
        }
        if (!backend.isOnline()) return err(ModelErrorKind.NO_INTERNET, "preflight: no active network with INTERNET capability")
        if (backend.freeBytes() < cfg.minFreeBytes) {
            return err(ModelErrorKind.INSUFFICIENT_STORAGE, "preflight: free=${backend.freeBytes()} < margin=${cfg.minFreeBytes}")
        }
        return null
    }

    private suspend fun runDownload(g: Int) {
        val started = clock()
        var attempt = 1
        set(g, ModelState.Downloading(ModelState.Phase.PREPARING, attempt, cfg.maxAttempts, started))
        store.pendingSince = started
        try {
            while (true) {
                // Always reconcile with the authoritative source before (re)trying.
                when (val c = checkDownloaded()) {
                    Checked.Yes -> { ready(g); return }
                    is Checked.Err -> { fail(g, c.error); return }
                    Checked.No -> Unit
                }
                val blocked = preflight()
                if (blocked != null) { fail(g, blocked); return }

                var failure: ModelError? = null
                try {
                    withTimeout(cfg.attemptTimeoutMs) { backend.download() }
                    set(g, ModelState.Downloading(ModelState.Phase.VERIFYING, attempt, cfg.maxAttempts, started))
                    when (val v = checkDownloaded()) {
                        Checked.Yes -> { ready(g); return }
                        is Checked.Err -> { fail(g, v.error); return }
                        Checked.No -> throw ModelBackendException(null, "Download finished but the model is still not reported as downloaded.")
                    }
                } catch (e: TimeoutCancellationException) {
                    log("Attempt $attempt timed out after ${cfg.attemptTimeoutMs} ms", e)
                    if (quietDownloaded()) { ready(g); return }
                    failure = err(ModelErrorKind.TIMEOUT, "TimeoutCancellationException after ${cfg.attemptTimeoutMs} ms (attempt $attempt)")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("Attempt $attempt failed", e)
                    if (quietDownloaded()) { ready(g); return }
                    failure = classify(e, backend.isOnline())
                }

                val f = failure ?: err(ModelErrorKind.UNKNOWN, "no failure recorded")
                if (!f.retryable || attempt >= cfg.maxAttempts) { fail(g, f); return }
                val wait = minOf(cfg.backoffMaxMs, cfg.backoffBaseMs shl (attempt - 1))
                set(g, ModelState.Downloading(ModelState.Phase.PREPARING, attempt + 1, cfg.maxAttempts, started, "${f.message} Retrying in ${(wait + 999) / 1000}s."))
                delay(wait)
                attempt++
                set(g, ModelState.Downloading(ModelState.Phase.PREPARING, attempt, cfg.maxAttempts, started))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Unexpected error in model download", e)
            fail(g, classify(e, backend.isOnline()))
        }
    }

    companion object {
        private fun msg(kind: ModelErrorKind) = when (kind) {
            ModelErrorKind.NO_INTERNET -> "No internet connection. Connect to Wi-Fi or mobile data and try again."
            ModelErrorKind.PLAY_SERVICES_UNAVAILABLE -> "Google Play services is missing, disabled or not working. ML Kit needs it to fetch the Hindi model. Enable or reinstall it, then try again."
            ModelErrorKind.PLAY_SERVICES_OUTDATED -> "Google Play services is out of date. Update it in the Play Store, then try again."
            ModelErrorKind.DOWNLOAD_FAILED -> "The Hindi model download failed. Check your connection and try again."
            ModelErrorKind.TIMEOUT -> "The model was not ready within the time limit. Google Play services may still be downloading it in the background."
            ModelErrorKind.INSUFFICIENT_STORAGE -> "Not enough free storage to download the model. Free some space and try again."
            ModelErrorKind.UNKNOWN -> "Unexpected ML Kit error while preparing the Hindi model."
        }

        private fun retryable(kind: ModelErrorKind) = kind == ModelErrorKind.DOWNLOAD_FAILED || kind == ModelErrorKind.TIMEOUT

        private fun err(kind: ModelErrorKind, technical: String) = ModelError(kind, msg(kind), technical, retryable(kind))

        /** Maps any throwable to a user-facing error. Pure function (unit-tested). The raw chain is kept in [ModelError.technical]. */
        fun classify(e: Throwable, online: Boolean): ModelError {
            val chain = generateSequence(e) { it.cause }.take(8).toList()
            val tech = chain.joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" }.take(700)
            val low = tech.lowercase()
            val mentionsPs = "play services" in low || "google play" in low
            val networkish = chain.any { it is UnknownHostException || it is ConnectException || it is SocketTimeoutException || it is SocketException } ||
                listOf("unable to resolve host", "network is unreachable", "no network", "network issue", "network_error", "connectivity").any { it in low }
            val kind = when {
                listOf("no space left", "not enough space", "insufficient storage", "enospc").any { it in low } -> ModelErrorKind.INSUFFICIENT_STORAGE
                mentionsPs && listOf("update", "outdated", "out of date").any { it in low } -> ModelErrorKind.PLAY_SERVICES_OUTDATED
                mentionsPs && listOf("unavailable", "not available", "missing", "disabled", "not installed").any { it in low } -> ModelErrorKind.PLAY_SERVICES_UNAVAILABLE
                networkish -> if (online) ModelErrorKind.DOWNLOAD_FAILED else ModelErrorKind.NO_INTERNET
                chain.any { it is ModelBackendException || it.javaClass.simpleName == "MlKitException" || it.javaClass.simpleName == "ApiException" } -> ModelErrorKind.DOWNLOAD_FAILED
                else -> ModelErrorKind.UNKNOWN
            }
            return ModelError(kind, msg(kind), tech, retryable(kind))
        }
    }
}
