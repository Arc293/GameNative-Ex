package app.gamenative.ex.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamenative.ex.clean.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CleanJobsContent(modifier: Modifier = Modifier, scroll: Boolean = true) {
    val context = LocalContext.current
    val repository = remember(context.applicationContext) { CleanDownloads.get(context.applicationContext) }
    val jobs by repository.jobs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(setOf<String>()) }
    fun action(id: String, operation: suspend () -> Unit) {
        pending = pending + id
        scope.launch {
            try { operation(); error = null }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Download action failed. Try again." }
            finally { pending = pending - id }
        }
    }
    Column(if (scroll) modifier.verticalScroll(rememberScrollState()) else modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Standalone depot files; no library registration or fixes.", style = MaterialTheme.typography.bodySmall)
        repository.recoveryMessage?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        if (jobs.isEmpty()) Text("No manual downloads yet. Choose Clean files in GameNative-Ex or on a Steam game page.")
        jobs.forEach { job ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(job.game.name, style = MaterialTheme.typography.titleMedium)
                    Text("Steam ${job.game.appId} · ${job.source} · ${job.branch} · ${job.status}")
                    val overallDone = job.depots.sumOf { it.bytesDone }
                    val overallKnownTotal = job.depots.mapNotNull { it.bytesTotal }.sum()
                    val hasUnknownTotal = job.depots.any { it.bytesTotal == null }
                    Text("Overall: ${Formatter.formatFileSize(context, overallDone)} / ${Formatter.formatFileSize(context, overallKnownTotal)}${if (hasUnknownTotal) " + unknown size" else " total"}")
                    if (!hasUnknownTotal && overallKnownTotal > 0) LinearProgressIndicator(progress = { (overallDone.toFloat() / overallKnownTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else if (job.status == CleanJobStatus.DOWNLOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Destination: ${job.destination}", style = MaterialTheme.typography.bodySmall)
                    job.message?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                    job.depots.forEach { progress ->
                        Text("${progress.depot.name} · depot ${progress.depot.depotId} · ${progress.status}", style = MaterialTheme.typography.labelLarge)
                        Text("${Formatter.formatFileSize(context, progress.bytesDone)} / ${progress.bytesTotal?.let { Formatter.formatFileSize(context, it) } ?: "Unknown size"}")
                        val total = progress.bytesTotal
                        if (total != null && total > 0) LinearProgressIndicator(progress = { (progress.bytesDone.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        else if (progress.status == CleanJobStatus.DOWNLOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(progress.outputPath, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (job.status) {
                            CleanJobStatus.QUEUED, CleanJobStatus.DOWNLOADING -> TextButton(onClick = { action(job.id) { repository.pause(job.id) } }, enabled = job.id !in pending) { Text("Pause") }
                            CleanJobStatus.PAUSED, CleanJobStatus.FAILED, CleanJobStatus.CANCELLED -> TextButton(onClick = { action(job.id) { repository.resume(job.id) } }, enabled = job.id !in pending) { Text(if (job.status == CleanJobStatus.FAILED) "Retry" else "Resume") }
                            else -> Unit
                        }
                        if (job.status !in setOf(CleanJobStatus.COMPLETED, CleanJobStatus.CANCELLED)) TextButton(onClick = { action(job.id) { repository.cancel(job.id) } }, enabled = job.id !in pending) { Text("Cancel") }
                    }
                }
            }
        }
        StoreFilesJobsContent()
    }
}
