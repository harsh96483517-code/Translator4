package com.harsh.pdfhinditranslator

import com.harsh.pdfhinditranslator.translation_engine.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class FakeBackend(var downloaded: Boolean = false) : ModelBackend {
    var online = true
    var free = Long.MAX_VALUE
    var ps = PlayServicesStatus.OK
    var downloadCalls = 0
    var isDownloadedThrows: Throwable? = null
    var onDownload: suspend (FakeBackend) -> Unit = { it.downloaded = true }

    override suspend fun isDownloaded(): Boolean {
        isDownloadedThrows?.let { throw it }
        return downloaded
    }
    override suspend fun download() { downloadCalls++; onDownload(this) }
    override fun isOnline() = online
    override fun freeBytes() = free
    override fun playServices() = ps
}

class FakeStore : ModelStore { override var pendingSince: Long = 0L }

@OptIn(ExperimentalCoroutinesApi::class)
class ModelRepositoryTest {
    private val cfg = ModelRepository.Config(
        attemptTimeoutMs = 1_000, maxAttempts = 3, backoffBaseMs = 100, backoffMaxMs = 1_000, minFreeBytes = 10, recoveryWindowMs = 10_000
    )
    private val logs = mutableListOf<Pair<String, Throwable?>>()

    private fun TestScope.repo(b: FakeBackend, s: FakeStore = FakeStore(), c: ModelRepository.Config = cfg) =
        ModelRepository(b, s, backgroundScope, c, { 1_000_000L + testScheduler.currentTime }, { m, t -> logs.add(m to t) })

    private fun failedKind(r: ModelRepository): ModelErrorKind = (r.state.value as ModelState.Failed).error.kind

    // 1. model already downloaded
    @Test fun alreadyDownloaded_neverCallsDownload() = runTest {
        val b = FakeBackend(downloaded = true)
        val r = repo(b)
        r.refresh()
        assertEquals(ModelState.Ready, r.state.value)
        r.startDownload().join()
        assertEquals(0, b.downloadCalls)
        assertEquals(ModelState.Ready, r.state.value)
    }

    // 2. first-time download
    @Test fun firstDownload_goesThroughDownloadingThenReady() = runTest {
        val b = FakeBackend()
        b.onDownload = { delay(500); it.downloaded = true }
        val s = FakeStore()
        val r = repo(b, s)
        val j = r.startDownload()
        runCurrent()
        assertTrue(r.state.value is ModelState.Downloading)
        assertTrue(s.pendingSince > 0)
        j.join()
        assertEquals(ModelState.Ready, r.state.value)
        assertEquals(1, b.downloadCalls)
        assertEquals(0L, s.pendingSince)
    }

    // 3. download failure: unknown errors are not retried, original exception is logged
    @Test fun unknownFailure_isNotRetried_andOriginalExceptionIsLogged() = runTest {
        val b = FakeBackend()
        val boom = IllegalStateException("boom")
        b.onDownload = { throw boom }
        val r = repo(b)
        r.startDownload().join()
        assertEquals(ModelErrorKind.UNKNOWN, failedKind(r))
        assertEquals(1, b.downloadCalls)
        assertTrue(logs.any { it.second === boom })
        assertTrue((r.state.value as ModelState.Failed).error.technical.contains("boom"))
    }

    // 3b. transient failure: retried with exponential backoff, then reported
    @Test fun transientFailure_retriesWithBackoff_thenFails() = runTest {
        val b = FakeBackend()
        b.onDownload = { throw ModelBackendException(17, "download failed") }
        val r = repo(b)
        r.startDownload().join()
        assertEquals(ModelErrorKind.DOWNLOAD_FAILED, failedKind(r))
        assertEquals(3, b.downloadCalls)
        assertTrue("backoff 100 + 200 ms expected", currentTime >= 300)
    }

    // 4. internet unavailable
    @Test fun noInternet_failsFastWithoutCallingMlKit() = runTest {
        val b = FakeBackend().apply { online = false }
        val r = repo(b)
        r.startDownload().join()
        assertEquals(ModelErrorKind.NO_INTERNET, failedKind(r))
        assertEquals(0, b.downloadCalls)
    }

    // 5. timeout (and pending flag is kept: ML Kit may still be working)
    @Test fun timeout_isRetriedThenReportedAsTimeout() = runTest {
        val b = FakeBackend()
        b.onDownload = { awaitCancellation() }
        val s = FakeStore()
        val r = repo(b, s, cfg.copy(maxAttempts = 2))
        r.startDownload().join()
        assertEquals(ModelErrorKind.TIMEOUT, failedKind(r))
        assertEquals(2, b.downloadCalls)
        assertTrue(s.pendingSince > 0)
    }

    // 6. retry after failure
    @Test fun retryAfterFailure_succeedsOnSecondAttempt() = runTest {
        val b = FakeBackend()
        b.onDownload = { if (it.downloadCalls == 1) throw ModelBackendException(17, "flaky") else it.downloaded = true }
        val r = repo(b)
        r.startDownload().join()
        assertEquals(ModelState.Ready, r.state.value)
        assertEquals(2, b.downloadCalls)
    }

    @Test fun beforeRetry_alreadyDownloadedModelIsDetected() = runTest {
        val b = FakeBackend()
        b.onDownload = { it.downloaded = true; throw ModelBackendException(17, "reported failure but the model arrived") }
        val r = repo(b)
        r.startDownload().join()
        assertEquals(ModelState.Ready, r.state.value)
        assertEquals(1, b.downloadCalls)
    }

    @Test fun permanentFailures_areNotRetried() = runTest {
        val outdated = FakeBackend().apply { ps = PlayServicesStatus.OUTDATED }
        val r1 = repo(outdated); r1.startDownload().join()
        assertEquals(ModelErrorKind.PLAY_SERVICES_OUTDATED, failedKind(r1))
        val missing = FakeBackend().apply { ps = PlayServicesStatus.UNAVAILABLE }
        val r2 = repo(missing); r2.startDownload().join()
        assertEquals(ModelErrorKind.PLAY_SERVICES_UNAVAILABLE, failedKind(r2))
        val full = FakeBackend().apply { free = 1 }
        val r3 = repo(full); r3.startDownload().join()
        assertEquals(ModelErrorKind.INSUFFICIENT_STORAGE, failedKind(r3))
        assertEquals(0, outdated.downloadCalls + missing.downloadCalls + full.downloadCalls)
    }

    // 7. app restart during download
    @Test fun restartDuringDownload_isRecoveredAsInterruptedThenReady() = runTest {
        val s = FakeStore().apply { pendingSince = 1_000_000L }
        val b = FakeBackend()
        val r = repo(b, s) // a brand-new repository == new process
        assertEquals(ModelState.Checking, r.state.value)
        r.refresh()
        assertEquals(ModelState.Interrupted, r.state.value)
        assertEquals(0, b.downloadCalls)
        b.downloaded = true // the background download finished meanwhile
        r.refresh()
        assertEquals(ModelState.Ready, r.state.value)
        assertEquals(0L, s.pendingSince)
    }

    @Test fun oldPendingFlag_isIgnored() = runTest {
        val s = FakeStore().apply { pendingSince = 1L } // far older than the recovery window
        val r = repo(FakeBackend(), s)
        r.refresh()
        assertEquals(ModelState.Missing, r.state.value)
    }

    // 8. duplicate requests
    @Test fun duplicateRequests_shareOneJobAndOneDownload() = runTest {
        val b = FakeBackend()
        b.onDownload = { delay(300); it.downloaded = true }
        val r = repo(b)
        val j1 = r.startDownload()
        val j2 = r.startDownload()
        assertSame(j1, j2)
        j1.join()
        assertEquals(1, b.downloadCalls)
    }

    // 9. cancellation: honest state, no stale overwrite
    @Test fun cancel_reportsStoppedWaitingAndStaleRunCannotOverwrite() = runTest {
        val b = FakeBackend()
        b.onDownload = { delay(10_000); it.downloaded = true }
        val r = repo(b, FakeStore(), cfg.copy(attemptTimeoutMs = 60_000))
        val j = r.startDownload()
        runCurrent()
        assertTrue(r.cancel())
        assertEquals(ModelState.Cancelled, r.state.value)
        advanceUntilIdle()
        assertEquals(ModelState.Cancelled, r.state.value)
        assertTrue(j.isCancelled)
        assertFalse("nothing left to cancel", r.cancel())
        b.downloaded = true // Google's download finished after all
        r.refresh()
        assertEquals(ModelState.Ready, r.state.value)
    }

    // 10. pipeline-triggered download shares the same job/state
    @Test fun ensureReady_usesRepositoryAndNeverDuplicates() = runTest {
        val b = FakeBackend()
        b.onDownload = { delay(200); it.downloaded = true }
        val r = repo(b)
        val manual = r.startDownload()
        val fromPipeline = async { r.ensureReady() }
        assertEquals(ModelState.Ready, fromPipeline.await())
        manual.join()
        assertEquals(1, b.downloadCalls)
        assertEquals(ModelState.Ready, r.ensureReady())
        assertEquals(1, b.downloadCalls)
    }

    @Test fun ensureReady_whenMissing_downloadsAndPublishesReady() = runTest {
        val b = FakeBackend()
        val r = repo(b)
        assertEquals(ModelState.Ready, r.ensureReady())
        assertEquals(ModelState.Ready, r.state.value)
        assertEquals(1, b.downloadCalls)
    }

    // 11. status synchronisation
    @Test fun refresh_followsRemoteModelManager_andNeverHidesErrorsAsMissing() = runTest {
        val b = FakeBackend(downloaded = true)
        val r = repo(b)
        r.refresh()
        assertEquals(ModelState.Ready, r.state.value)
        b.downloaded = false // model deleted from outside
        r.refresh()
        assertEquals(ModelState.Missing, r.state.value)

        val broken = FakeBackend().apply { isDownloadedThrows = IOException("play services died") }
        val r2 = repo(broken)
        r2.refresh()
        assertTrue("must be Failed, not Missing", r2.state.value is ModelState.Failed)
    }

    @Test fun refresh_doesNotOverrideActiveDownload() = runTest {
        val b = FakeBackend()
        b.onDownload = { delay(500); it.downloaded = true }
        val r = repo(b)
        val j = r.startDownload()
        runCurrent()
        r.refresh()
        assertTrue(r.state.value is ModelState.Downloading)
        j.join()
        assertEquals(ModelState.Ready, r.state.value)
    }

    @Test fun classify_mapsNetworkStorageAndPlayServicesErrors() {
        assertEquals(ModelErrorKind.DOWNLOAD_FAILED, ModelRepository.classify(UnknownHostException("x"), online = true).kind)
        assertEquals(ModelErrorKind.NO_INTERNET, ModelRepository.classify(UnknownHostException("x"), online = false).kind)
        assertEquals(ModelErrorKind.INSUFFICIENT_STORAGE, ModelRepository.classify(IOException("No space left on device"), true).kind)
        assertEquals(ModelErrorKind.PLAY_SERVICES_OUTDATED, ModelRepository.classify(IllegalStateException("Google Play services update required"), true).kind)
        assertEquals(ModelErrorKind.UNKNOWN, ModelRepository.classify(IllegalArgumentException("odd"), true).kind)
        // mentioning Play services alone must NOT be reported as "Play services unavailable"
        assertEquals(ModelErrorKind.UNKNOWN, ModelRepository.classify(RuntimeException("Google Play services call failed"), true).kind)
        assertFalse(ModelRepository.classify(IllegalArgumentException("odd"), true).retryable)
    }
}
