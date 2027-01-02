package app.gamenative.ex.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.data.GameSource
import app.gamenative.data.LibraryItem
import app.gamenative.ex.storefiles.StoreFilesDownloads
import app.gamenative.ex.storefiles.StoreFilesPaths
import app.gamenative.ex.storefiles.StoreFilesStatus
import app.gamenative.ui.components.getPathFromTreeUri
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StoreFilesButton(item: LibraryItem) {
    if (!StoreFilesDownloads.supports(item.gameSource) || item.isRecommended) return
    var open by rememberSaveable(item.appId) { mutableStateOf(false) }
    FilledTonalButton(onClick = { open = true }) { Text(stringResource(R.string.ex_store_files_title)) }
    if (open) Dialog(
        onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.ex_store_files_close)) }
                StoreFilesScreen(item)
            }
        }
    }
}

@Composable
private fun StoreFilesScreen(item: LibraryItem) {
    val context = LocalContext.current
    val repo = remember(context.applicationContext) { StoreFilesDownloads.get(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val default = remember { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath }
    var destination by rememberSaveable(item.appId) { mutableStateOf(default) }
    var starting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var permissionRevision by remember { mutableIntStateOf(0) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissionRevision++ }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { permissionRevision++ }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val path = if (uri.authority in setOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents")) getPathFromTreeUri(context, uri) else null
            if (path == null || !File(path).isAbsolute) error = context.getString(R.string.ex_store_files_local_only)
            else { destination = path; error = null }
        }
    }

    val valid = destination.isNotBlank() && File(destination).isAbsolute && !destination.contains("://")
    // The existing native store engines need a real filesystem path, not a SAF document URI.
    val writable = permissionRevision.let {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    val output = remember(destination, item.appId, item.name) {
        if (!valid) null else runCatching { StoreFilesPaths.output(File(destination), item.name, item.gameSource.name, item.gameSource.idOf(item.appId)).absolutePath }.getOrNull()
    }
    Text(stringResource(R.string.ex_store_files_title), style = MaterialTheme.typography.titleLarge)
    Text(item.name, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.ex_store_files_explanation))
    if (item.gameSource == GameSource.GOG || item.gameSource == GameSource.EPIC) {
        Text(stringResource(R.string.ex_store_files_language, PrefManager.containerLanguage), style = MaterialTheme.typography.bodySmall)
    }
    OutlinedTextField(destination, { destination = it; error = null }, label = { Text(stringResource(R.string.ex_store_files_destination)) },
        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !starting, isError = !valid)
    OutlinedButton(onClick = { picker.launch(null) }, enabled = !starting) { Text(stringResource(R.string.ex_store_files_choose)) }
    output?.let { Text(stringResource(R.string.ex_store_files_output, it), style = MaterialTheme.typography.bodySmall) }
    if (!writable) {
        Text(stringResource(R.string.ex_store_files_permission))
        OutlinedButton(enabled = !starting, onClick = {
            if (Build.VERSION.SDK_INT >= 30) {
                runCatching { settings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))) }
                    .onFailure { error = context.getString(R.string.ex_store_files_permission) }
            } else permissions.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }) { Text(stringResource(R.string.ex_store_files_allow)) }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    Button(enabled = !starting && writable && output != null && repo.historyError == null, onClick = {
        starting = true
        scope.launch {
            try {
                repo.start(item, destination, PrefManager.containerLanguage)
                error = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message?.takeIf { !it.contains("http") } ?: context.getString(R.string.ex_store_files_failed) }
            finally { starting = false }
        }
    }) { Text(stringResource(R.string.ex_store_files_start)) }
    if (starting) LinearProgressIndicator(Modifier.fillMaxWidth())
    StoreFilesJobsContent(item)
}

@Composable
internal fun StoreFilesJobsContent(item: LibraryItem? = null) {
    val context = LocalContext.current
    val repo = remember(context.applicationContext) { StoreFilesDownloads.get(context.applicationContext) }
    val jobs by repo.jobs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(setOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun perform(id: String, action: suspend () -> Unit) {
        pending = pending + id
        scope.launch {
            try { action(); error = null }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message?.takeIf { !it.contains("http") } ?: context.getString(R.string.ex_store_files_failed) }
            finally { pending = pending - id }
        }
    }
    val visible = jobs.filter { item == null || (it.source == item.gameSource && it.gameId == item.gameSource.idOf(item.appId)) }
    Text(stringResource(R.string.ex_store_files_jobs), style = MaterialTheme.typography.titleMedium)
    repo.historyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (visible.isEmpty()) Text(stringResource(R.string.ex_store_files_empty), style = MaterialTheme.typography.bodySmall)
    visible.forEach { job ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(job.title, style = MaterialTheme.typography.titleMedium)
                val status = when (job.status) {
                    StoreFilesStatus.QUEUED -> R.string.ex_store_files_queued
                    StoreFilesStatus.DOWNLOADING -> R.string.ex_store_files_downloading
                    StoreFilesStatus.PAUSED -> R.string.ex_store_files_paused
                    StoreFilesStatus.COMPLETED -> R.string.ex_store_files_completed
                    StoreFilesStatus.FAILED -> R.string.ex_store_files_failed
                    StoreFilesStatus.CANCELLED -> R.string.ex_store_files_cancelled
                }
                Text("${job.source.name} · ${stringResource(status)}")
                Text(job.output, style = MaterialTheme.typography.bodySmall)
                if (job.message.isNotBlank()) Text(job.message, style = MaterialTheme.typography.bodySmall)
                if (job.bytesTotal > 0) {
                    Text("${Formatter.formatFileSize(context, job.bytesDone)} / ${Formatter.formatFileSize(context, job.bytesTotal)}")
                    LinearProgressIndicator(progress = { (job.bytesDone.toFloat() / job.bytesTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else if (job.active) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (job.active) {
                        TextButton(onClick = { perform(job.id) { repo.pause(job.id) } }, enabled = job.id !in pending) { Text(stringResource(R.string.ex_store_files_pause)) }
                    } else if (job.status != StoreFilesStatus.COMPLETED) {
                        TextButton(onClick = { perform(job.id) { repo.resume(job.id) } }, enabled = job.id !in pending) { Text(stringResource(R.string.ex_store_files_resume)) }
                    }
                    if (job.status !in setOf(StoreFilesStatus.COMPLETED, StoreFilesStatus.CANCELLED)) TextButton(
                        onClick = { perform(job.id) { repo.cancel(job.id) } }, enabled = job.id !in pending
                    ) { Text(stringResource(R.string.ex_store_files_cancel)) }
                }
            }
        }
    }
}
