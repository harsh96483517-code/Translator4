package com.harsh.pdfhinditranslator.worker

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.harsh.pdfhinditranslator.core.TranslateOptions
import com.harsh.pdfhinditranslator.data.AppDb
import com.harsh.pdfhinditranslator.domain.Outcome
import com.harsh.pdfhinditranslator.domain.TranslationPipeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

object JobRunner {
    fun enqueue(ctx: Context, docId: String, opts: TranslateOptions) {
        val req = OneTimeWorkRequestBuilder<TranslateWorker>()
            .setInputData(workDataOf("docId" to docId, "opts" to opts.toJson()))
            .addTag("translate")
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(docId, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context, docId: String) {
        WorkManager.getInstance(ctx).cancelUniqueWork(docId)
    }
}

class TranslateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private fun notif(text: String, ongoing: Boolean): Notification =
        NotificationCompat.Builder(applicationContext, "jobs")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("PDF Hindi Translator")
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()

    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(1001, notif("Translating PDF…", true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    override suspend fun doWork(): Result {
        val id = inputData.getString("docId") ?: return Result.failure()
        val opts = TranslateOptions.fromJson(inputData.getString("opts") ?: "{}")
        val dao = AppDb.get(applicationContext).dao()
        try { setForeground(getForegroundInfo()) } catch (_: Exception) { /* background start restrictions: keep going */ }
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        return try {
            dao.setStatus(id, "RUNNING", null)
            when (val r = TranslationPipeline(applicationContext).run(id, opts)) {
                is Outcome.Done -> {
                    nm.notify(1002, notif("Hindi PDF is ready.", false))
                    Result.success()
                }
                is Outcome.Review -> Result.success()
                is Outcome.Failed -> {
                    dao.setStatus(id, "FAILED", r.message)
                    Result.failure()
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { dao.setStatus(id, "CANCELLED", null) }
            throw e
        } catch (e: Throwable) {
            val msg = if (e is OutOfMemoryError) "The device ran out of memory on this page. Retry (progress is saved) or translate fewer pages at a time."
            else "Unexpected error: ${e.message ?: e.javaClass.simpleName}"
            dao.setStatus(id, "FAILED", msg)
            Result.failure()
        }
    }
}
