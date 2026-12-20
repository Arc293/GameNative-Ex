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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.gamenative.R
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.ex.hubcap.TokenStatus
import app.gamenative.ex.clean.*
import app.gamenative.ui.components.getPathFromTreeUri
import java.io.File

@Composable
fun CleanFilesButton(appId: Int, name: String) {
    var open by remember { mutableStateOf(false) }
    FilledTonalButton(onClick = { open = true }) { Text(stringResource(R.string.clean_files_title)) }
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                TextButton(onClick = { open = false }) { Text("Close") }
                CleanFilesScreen(initialGame = CleanGame(appId, name))
            }
        }
    }
}

@Composable
fun CleanFilesScreen(
    initialGame: CleanGame? = null,
    initialSource: CleanSource = CleanSource.STEAM,
    model: CleanFilesViewModel = viewModel(),
    onTokenUpdated: () -> Unit = {},
) {
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val defaultDestination = remember { File(context.getExternalFilesDir(null) ?: context.filesDir, "CleanFiles").absolutePath }
    val internalFolder = remember { File(context.filesDir, "CleanFiles").canonicalPath }
    var destination by rememberSaveable { mutableStateOf(defaultDestination) }
    var destinationError by remember { mutableStateOf<String?>(null) }
    var permissionRevision by remember { mutableIntStateOf(0) }
    fun canWriteExternal(): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissionRevision++ }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { permissionRevision++ }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (uri.authority != "com.android.externalstorage.documents") destinationError = "Choose a local device, SD card or USB folder. Cloud folders cannot receive native downloads."
            else {
                val path = getPathFromTreeUri(context, uri)
                if (path == null || !File(path).isAbsolute) destinationError = "Could not resolve this folder to a local path. Enter its path below."
                else { destination = path; destinationError = null }
            }
        }
    }
    LaunchedEffect(initialGame?.appId, initialSource) { model.prefill(initialGame, initialSource) }
    val locked = state.busy != null
    val validPath = destination.isNotBlank() && File(destination).isAbsolute && !destination.contains("://")
    val internalDestination = runCatching {
        val path = File(destination).canonicalPath
        listOfNotNull(context.getExternalFilesDir(null), context.filesDir).any { root -> path == root.canonicalPath || path.startsWith(root.canonicalPath + File.separator) }
    }.getOrDefault(false)
    // Reading the revision causes a fresh permission check after returning from system settings.
    val storageGranted = permissionRevision.let { internalDestination || canWriteExternal() }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Text(stringResource(R.string.clean_files_title), style = MaterialTheme.typography.titleLarge) }
        item { Text(stringResource(R.string.clean_files_explanation)) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CleanSource.entries.forEach { source -> FilterChip(selected = state.source == source, onClick = { model.source(source) }, enabled = !state.starting, label = { Text(if (source == CleanSource.STEAM) "Steam account" else "Hubcap") }) }
            }
        }
        if (state.source == CleanSource.HUBCAP) item {
            val hubcap = remember(context) { HubcapRepository.get(context) }
            val token by hubcap.tokenStatus.collectAsStateWithLifecycle()
            LaunchedEffect(hubcap) { if (token == TokenStatus.Checking) hubcap.checkTokenStatus() }
            HubcapConnection(token, locked, onTokenUpdated)
        }
        item { Text(if (state.source == CleanSource.HUBCAP) "Saved bundles are reused. Fetching or refreshing missing manifests may use Hubcap quota; each fetch requires your action." else "Uses your signed-in Steam account and its available depots.", style = MaterialTheme.typography.bodySmall) }
        item {
            OutlinedTextField(state.query, model::query, label = { Text("Game name or Steam app ID") }, singleLine = true, enabled = !state.starting, modifier = Modifier.fillMaxWidth())
            Button(onClick = model::search, enabled = !locked && state.query.isNotBlank()) { Text("Find game") }
        }
        items(state.games, key = { it.appId }) { game ->
            OutlinedButton(onClick = { model.choose(game) }, enabled = !locked, modifier = Modifier.fillMaxWidth()) { Text("${game.name} · ${game.appId}") }
        }
        state.game?.let { game ->
            item {
                Text("${game.name} · Steam ${game.appId}", style = MaterialTheme.typography.titleMedium)
                Text("Branch (accessible, unencrypted)", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.branches.forEach { branch -> FilterChip(selected = state.branch == branch, onClick = { model.branch(branch) }, enabled = !locked, label = { Text(branch) }) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.discover() }, enabled = !locked) { Text(if (state.source == CleanSource.HUBCAP) "Fetch manifests" else "Load depots") }
                    OutlinedButton(onClick = { model.discover(true) }, enabled = !locked) { Text("Refresh manifests") }
                }
            }
        }
        state.busy?.let { label -> item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(label, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (!state.starting) TextButton(onClick = model::cancel) { Text("Cancel") }
        } }
        state.message?.let { message -> item { Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } }
        state.discovery?.let { discovery ->
            if (discovery.depots.isEmpty()) item { Text("No accessible depots for this branch. Choose another branch or refresh manifests.") }
            item { Text("Select depots · all platforms", style = MaterialTheme.typography.titleMedium) }
            items(discovery.depots, key = { it.depotId }) { depot ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = depot.depotId in state.selection.ids, onCheckedChange = { model.toggle(depot) }, enabled = !locked && depot.unavailableReason == null, modifier = Modifier.semantics { contentDescription = "Select depot ${depot.depotId} ${depot.name}" })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${depot.name} · ${depot.depotId}", style = MaterialTheme.typography.titleSmall)
                            Text("${depot.platform.ifBlank { "All OS" }} · ${depot.architecture.ifBlank { "Any architecture" }} · ${depot.language.ifBlank { "All languages" }}")
                            Text("Manifest ${depot.manifestId} · ${depot.bytesTotal?.let { Formatter.formatFileSize(context, it) } ?: "Size unknown"}", style = MaterialTheme.typography.bodySmall)
                            depot.unavailableReason?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item {
                OutlinedTextField(destination, { destination = it; destinationError = null }, label = { Text("Local destination folder") }, enabled = !locked, isError = !validPath || destinationError != null, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { picker.launch(null) }, enabled = !locked) { Text("Choose folder") }
                TextButton(onClick = { destination = internalFolder; destinationError = null }, enabled = !locked) { Text("Use internal app folder") }
                if (destination == internalFolder) Text("Private app storage supports Linux filesystem features. These files are removed if you uninstall the app.", style = MaterialTheme.typography.bodySmall)
                destinationError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                if (!validPath) Text("Enter an absolute local filesystem path.", color = MaterialTheme.colorScheme.error)
                if (!storageGranted && validPath) {
                    Text("Allow all files access to write directly to your chosen external folder. Then return here and start the download.")
                    OutlinedButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 30) {
                            runCatching { settings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))) }
                                .onFailure { destinationError = "Open Android Settings and allow all files access for this app." }
                        } else permissions.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                    }, enabled = !locked) { Text("Allow folder access") }
                }
                val selected = discovery.depots.filter { it.depotId in state.selection.ids }
                val known = selected.mapNotNull { it.bytesTotal }.sum()
                Text("${selected.size} depots · ${Formatter.formatFileSize(context, known)}${if (selected.any { it.bytesTotal == null }) " + unknown size" else " total"}", style = MaterialTheme.typography.titleSmall)
                if (validPath) selected.forEach { depot -> Text(runCatching { CleanPaths.outputPath(destination, discovery.game, depot) }.getOrDefault("Output path unavailable"), style = MaterialTheme.typography.bodySmall) }
                Button(onClick = { model.start(destination.trim()) }, enabled = !locked && selected.isNotEmpty() && validPath && storageGranted, modifier = Modifier.fillMaxWidth()) { Text("Download selected clean files") }
            }
        }
        item { Text("Manual downloads", style = MaterialTheme.typography.titleMedium) }
        item { CleanJobsContent(modifier = Modifier.fillMaxWidth(), scroll = false) }
    }
}
