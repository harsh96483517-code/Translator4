package com.harsh.pdfhinditranslator.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harsh.pdfhinditranslator.translation_engine.ModelErrorKind
import com.harsh.pdfhinditranslator.translation_engine.ModelState
import kotlinx.coroutines.delay

private val Green = Color(0xFF2E9E5B)
private val Red = Color(0xFFD33C3C)

private fun errorTitle(k: ModelErrorKind) = when (k) {
    ModelErrorKind.NO_INTERNET -> "No internet connection"
    ModelErrorKind.PLAY_SERVICES_UNAVAILABLE -> "Google Play services unavailable"
    ModelErrorKind.PLAY_SERVICES_OUTDATED -> "Google Play services needs an update"
    ModelErrorKind.DOWNLOAD_FAILED -> "Model download failed"
    ModelErrorKind.TIMEOUT -> "Model preparation timed out"
    ModelErrorKind.INSUFFICIENT_STORAGE -> "Not enough storage"
    ModelErrorKind.UNKNOWN -> "Unknown ML Kit error"
}

private fun openPlayStore(ctx: Context) {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.gms")).addFlags(flags))
    } catch (e: Exception) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.gms")).addFlags(flags))
        } catch (_: Exception) { }
    }
}

/**
 * Status card for the Hindi model. It only shows what is actually known: ML Kit exposes no byte progress,
 * so while downloading the bar is indeterminate and no percentage or size is ever shown.
 */
@Composable
fun ModelCardContent(vm: MainVm) {
    val st by vm.modelState.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    Text("Hindi translation model", fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    when (val s = st) {
        ModelState.Checking -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Checking model status…", style = MaterialTheme.typography.bodySmall)
        }
        ModelState.Missing -> {
            Text("Not on this device yet. It is fetched once through Google Play services and then works offline.")
            Spacer(Modifier.height(10.dp))
            GradientButton("Download Hindi model", Modifier.fillMaxWidth(), icon = Icons.Filled.FileDownload) { vm.downloadModel() }
        }
        is ModelState.Downloading -> {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(s.startedAt) {
                while (true) { now = System.currentTimeMillis(); delay(1000) }
            }
            val secs = ((now - s.startedAt) / 1000).coerceAtLeast(0)
            LinearProgressIndicator(Modifier.fillMaxWidth()) // indeterminate on purpose: no reliable byte progress exists
            Spacer(Modifier.height(6.dp))
            Text(
                if (s.phase == ModelState.Phase.VERIFYING) "Verifying the downloaded model…" else "Google Play services is preparing the model…",
                fontWeight = FontWeight.Bold
            )
            Text("Attempt ${s.attempt} of ${s.maxAttempts} • waiting ${secs}s", style = MaterialTheme.typography.bodySmall)
            s.retryNote?.let { Text(it, color = Color(0xFFE08A00), style = MaterialTheme.typography.bodySmall) }
            Text("ML Kit does not report download progress, so no percentage is shown.", style = MaterialTheme.typography.bodySmall)
            TextButton({ vm.cancelModelDownload() }) { Text("Stop waiting") }
            Text(
                "ML Kit cannot cancel a download. This only stops waiting here; Google Play services may still finish it in the background.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        ModelState.Ready -> Text("✓ The model is on this device. Offline translation works without internet.", color = Green)
        ModelState.Interrupted -> {
            Text("A download was started earlier and the model is not here yet. It may still be running inside Google Play services.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ vm.refreshModel() }) { Text("Check status") }
                Button({ vm.downloadModel() }) { Text("Resume") }
            }
        }
        ModelState.Cancelled -> {
            Text("Stopped waiting. ML Kit cannot cancel downloads, so Google Play services may still be downloading the model. Check status in a moment.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ vm.refreshModel() }) { Text("Check status") }
                Button({ vm.downloadModel() }) { Text("Download again") }
            }
        }
        is ModelState.Failed -> {
            Text(errorTitle(s.error.kind), color = Red, fontWeight = FontWeight.Bold)
            Text(s.error.message)
            Text("Details: ${s.error.technical}", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.downloadModel() }) { Text("Try again") }
                if (s.error.kind == ModelErrorKind.PLAY_SERVICES_OUTDATED || s.error.kind == ModelErrorKind.PLAY_SERVICES_UNAVAILABLE) {
                    OutlinedButton({ openPlayStore(ctx) }) { Text("Open Play Store") }
                }
            }
        }
    }
}
