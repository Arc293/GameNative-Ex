package app.gamenative.ex.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.service.SteamService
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ex.ExIntegration
import app.gamenative.ex.GameNativeSetup
import androidx.compose.ui.semantics.contentDescription
import app.gamenative.ex.tools.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

@Composable
fun ExFixesButton(appId: Int) {
    var open by remember { mutableStateOf(false) }
    FilledTonalButton(onClick = { open = true }) { Text("Fixes") }
    if (open) Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Game fixes", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = { open = false }) { Text("Close") }
                }
                ExToolsScreen(initialGameId = appId, allowGameChange = false)
            }
        }
    }
}

private data class PendingFix(val provider: FixProvider, val request: FixRequest, val preview: FixPreview)

@Composable
internal fun GameToolsContent(game: ToolGameContext, onChangeGame: (() -> Unit)?, initialPayload: File? = null) {
    val context = LocalContext.current
    val service = remember { ToolsService(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("steamidra-ui", 0) }
    val id = game.appId.toString()
    var providerId by rememberSaveable { mutableStateOf("online-fix") }
    var payload by remember { mutableStateOf(initialPayload) }
    val recentStore = remember { RecentToolImports(File(context.noBackupFilesDir, "steamidra-tools/recent-imports.properties"), service.stagingDirectory) }
    var recentImports by remember { mutableStateOf<List<RecentToolImport>>(emptyList()) }
    var dlcStatus by remember { mutableStateOf<DlcStatus?>(game.dlc) }
    var backupRoot by rememberSaveable { mutableStateOf("game") }
    var backupRootInfo by remember { mutableStateOf("") }
    var archivePassword by remember { mutableStateOf("online-fix.me") }
    var executable by rememberSaveable { mutableStateOf(game.executable.selected) }
    var chooseExecutable by remember { mutableStateOf(false) }
    var dlc by rememberSaveable { mutableStateOf(game.dlc.installedIds.joinToString(",")) }
    var gameName by rememberSaveable { mutableStateOf(game.name) }
    var saveFolders by rememberSaveable { mutableStateOf(prefs.getString("saveFolders", "saves") ?: "saves") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var canCancel by remember { mutableStateOf(true) }
    var job by remember { mutableStateOf<Job?>(null) }
    var pending by remember { mutableStateOf<PendingFix?>(null) }
    var history by remember { mutableStateOf<List<ToolOperation>>(emptyList()) }
    var backups by remember { mutableStateOf<List<SaveBackup>>(emptyList()) }
    var crakGames by remember { mutableStateOf<List<CrakGame>>(emptyList()) }
    var crakQuery by rememberSaveable { mutableStateOf(game.name) }
    var steamlessQueued by remember { mutableStateOf(false) }
    var automaticSetup by remember { mutableStateOf<Boolean?>(null) }
    var disableAutomaticSetup by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        try { automaticSetup = withContext(Dispatchers.IO) { GameNativeSetup.isAutomatic(context, game.appId) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { status = error.message ?: "Could not read game setup mode" }
        steamlessQueued = id.toIntOrNull()?.takeIf { it > 0 }?.let { appId ->
            withContext(Dispatchers.IO) { ExIntegration.hasQueuedSteamless(context, appId) }
        } ?: false
    }
    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) {
                recentImports = recentStore.list()
                history = service.journal.history(id)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { status = error.message ?: "Could not load recent imports" }
    }
    var restoreBackup by remember { mutableStateOf<String?>(null) }
    var restoreOperation by remember { mutableStateOf<String?>(null) }
    val provider = service.providers.first { it.id == providerId }

    fun perform(label: String, cancel: Boolean = true, block: suspend () -> String) {
        if (job?.isActive == true) return
        job = scope.launch {
            busy = label
            canCancel = cancel
            status = null
            try { status = withContext(Dispatchers.IO) { block() } }
            catch (cancelled: CancellationException) { status = "Operation cancelled"; throw cancelled }
            catch (error: Exception) { status = error.message ?: "Operation failed" }
            finally { busy = null }
        }
    }
    fun selectedAppId(): Int = game.appId
    fun target(): FixTarget = FixTarget(id, game.root ?: error("Install this game before applying tools or backing up files"))
    fun wineTarget(): FixTarget = FixTarget(id, game.wineUserRoot ?: error("This game has no Wine user data yet. Launch it once before backing up Wine user data."))
    fun backupTarget(): FixTarget = if (backupRoot == "wine") wineTarget() else target()
    fun request(): FixRequest {
        val launch = game.launchOptions.entries.firstOrNull { it.key.equals(executable.replace('\\', '/').removePrefix("./"), true) }?.value ?: ToolLaunchOptions()
        return FixRequest(target(), payload, mapOf("appId" to id, "gameName" to gameName, "executable" to executable, "dlcIds" to dlc,
            "language" to (prefs.getString("language", "english") ?: "english"), "launchArguments" to launch.arguments,
            "workingDirectory" to launch.workingDirectory, "injectExtraDlls" to game.injectExtraDlls.toString()))
    }

    LaunchedEffect(backupRoot) {
        backups = emptyList()
        backupRootInfo = ""
        val root = if (backupRoot == "wine") game.wineUserRoot else game.root
        if (root != null) {
            try {
                val details = withContext(Dispatchers.IO) {
                    val folders = root.listFiles().orEmpty().filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.map { it.name }.sorted()
                    ("${root.absolutePath}\nFolders: ${folders.joinToString().ifBlank { "None" }}") to service.saves.list(id).filter { it.rootPath == root.canonicalPath }
                }
                backupRootInfo = details.first
                backups = details.second
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { status = error.message ?: "Could not load backups" }
        }
    }

    val importZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform("Importing tool archive") {
            val archive = File(context.cacheDir, "gamenative-ex-${UUID.randomUUID()}.zip")
            try {
                context.contentResolver.openInputStream(uri)?.use { source ->
                    archive.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 1024L * 1024 * 1024) { "Tool archive exceeds 1 GB" }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: error("Cannot read selected archive")
                val imported = runInterruptible { service.importArchive(archive, archivePassword) }
                val sourceName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: "Imported archive"
                recentImports = recentStore.record(imported, sourceName)
                payload = imported
                "Tool payload imported. Preview changes before applying."
            } finally { archive.delete() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Tools run only when you apply them. Existing files are backed up for restore.")
                HubCard(game.name, "Steam $id", appId = game.appId) {
                    Text(game.root?.path ?: "Not installed — searches and manifest details are available. Install the game before applying fixes or backing up files.", style = MaterialTheme.typography.bodySmall)
                    game.warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Automatic GameNative setup", style = MaterialTheme.typography.titleSmall)
                            Text(if (automaticSetup == false) "Off · use Ex fixes" else "Default · follows this game's GameNative launch settings", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = automaticSetup == true, enabled = busy == null && automaticSetup != null,
                            modifier = Modifier.semantics { contentDescription = "Automatic GameNative setup" },
                            onCheckedChange = { enabled ->
                                if (!enabled) disableAutomaticSetup = true
                                else perform("Enabling automatic setup", false) {
                                    GameNativeSetup.controller(context).setAutomatic(game.appId, true)
                                    automaticSetup = true
                                    pending = null
                                    "GameNative will prepare this game on its next launch."
                                }
                            })
                    }
                    if (automaticSetup == true) Text("Turn this off to restore GameNative's recorded changes and apply Ex fixes.", style = MaterialTheme.typography.bodySmall)
                    if (onChangeGame != null) TextButton(onClick = onChangeGame, enabled = busy == null) { Text("Change game") }
                }
            }
            item {
                Text("Fix providers", style = MaterialTheme.typography.titleLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    service.providers.forEach { item -> FilterChip(selected = item.id == providerId, onClick = { providerId = item.id; pending = null; archivePassword = if (item.id == "online-fix") "online-fix.me" else "cs.rin.ru" }, label = { Text(item.displayName) }, enabled = busy == null) }
                }
            }
            if (providerId == "crakfiles") {
                item {
                    OutlinedTextField(crakQuery, { crakQuery = it }, label = { Text("CrakFiles game search") }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { perform("Searching CrakFiles") { crakGames = service.catalog.search(crakQuery, runInterruptible { service.catalog.fetch() }); "${crakGames.size} matches" } }, enabled = busy == null) { Text("Search CrakFiles") }
                }
                items(crakGames) { game ->
                    HubCard(game.name, "${game.fixes.size} available files") {
                        game.fixes.forEach { fix ->
                            TextButton(onClick = { perform("Downloading ${fix.filename}") {
                                val imported = runInterruptible {
                                    service.catalog.withDownloadedArchive(fix, context.cacheDir) { archive ->
                                        service.importArchive(archive, archivePassword)
                                    }
                                }
                                recentImports = recentStore.record(imported, fix.filename)
                                payload = imported
                                pending = null
                                "Payload ready. Preview to inspect changes."
                            } }, enabled = busy == null) { Text(fix.filename) }
                        }
                    }
                }
            }
            item {
                HubCard(provider.displayName, when (providerId) {
                    "online-fix" -> "Browse Online Fix, then import the downloaded ZIP payload."
                    "crakfiles" -> "Search the CrakFiles catalog or import a ZIP payload."
                    "goldberg", "coldclient" -> "Uses bundled Goldberg components, or your imported payload. ColdClient also needs the game executable."
                    "coldloader" -> "Import matching ColdLoader DLLs: coldloader.dll (or the x86/x64 version), a version.dll or winmm.dll proxy, and steamclient.dll or steamclient64.dll. Select the original game executable."
                    "steamless" -> "Uses the selected game executable. After confirmation, Steamless runs during the next game launch and records a restorable backup."
                    "uplay-r1", "uplay-r2" -> "Import the matching Uplay unlocker payload. Its configuration enables all DLC using an empty blacklist; individual DLC IDs are not supported."
                    else -> "Import the matching unlocker payload and choose DLC IDs before preview."
                }) {
                    if (providerId == "online-fix") {
                        OutlinedTextField(gameName, { gameName = it }, label = { Text("Game name for browser search") }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = {
                            val uri = Uri.parse("https://online-fix.me/index.php?do=search&subaction=search&story=${Uri.encode(gameName)}")
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (error: Exception) { status = error.message ?: "No browser available" }
                        }) { Text("Browse Online Fix") }
                    }
                    if (providerId in listOf("coldclient", "coldloader", "steamless")) {
                        OutlinedTextField(executable, { executable = it; pending = null }, label = { Text("Executable path relative to game folder") }, modifier = Modifier.fillMaxWidth(), enabled = busy == null)
                        game.executable.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (game.executable.choices.isNotEmpty()) TextButton(onClick = { chooseExecutable = true }, enabled = busy == null) { Text("Choose executable") }
                        if (game.executable.selected.isNotBlank() && executable != game.executable.selected) TextButton(onClick = { executable = game.executable.selected }, enabled = busy == null) { Text("Use configured executable") }
                    }
                    if (providerId in listOf("goldberg", "coldclient", "coldloader", "smokeapi", "creamapi")) OutlinedTextField(dlc, { dlc = it }, label = { Text("DLC app IDs, separated by commas") }, modifier = Modifier.fillMaxWidth())
                    if (providerId != "steamless") {
                        OutlinedTextField(archivePassword, { archivePassword = it }, label = { Text("Archive password (if required)") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                        Text(if (payload == null) "No imported payload selected" else "Imported payload ready for preview", style = MaterialTheme.typography.bodySmall)
                        if (payload != null) TextButton(onClick = { perform("Clearing payload selection") { recentStore.select(null); payload = null; "Using provider defaults where available" } }, enabled = busy == null) { Text("Clear imported payload") }
                        OutlinedButton(onClick = { importZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/x-rar-compressed", "application/vnd.rar", "application/x-7z-compressed", "application/octet-stream")) }, enabled = busy == null) { Text("Import archive") }
                    } else if (steamlessQueued) {
                        Text("Steamless is queued for the next game launch.")
                        TextButton(onClick = { perform("Cancelling queued Steamless") {
                            ExIntegration.cancelQueuedSteamless(context, selectedAppId())
                            steamlessQueued = false
                            "Queued Steamless cancelled"
                        } }, enabled = busy == null) { Text("Cancel queued Steamless") }
                    }
                    val previewBlocker = when {
                        game.root == null -> "Install this game before previewing fixes."
                        automaticSetup == null -> "Game setup mode is unavailable or still loading."
                        automaticSetup == true -> "Turn off Automatic GameNative setup above to preview manual fixes."
                        providerId == "crakfiles" && payload == null -> "Download a CrakFiles file or import an archive before previewing."
                        providerId in listOf("coldclient", "coldloader", "steamless") && executable.isBlank() -> "Choose the game executable before previewing."
                        else -> null
                    }
                    previewBlocker?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (providerId == "coldloader" && executable != game.executable.selected) {
                        Text("ColdLoader patches the selected executable's folder. Select the same executable in the game's launch settings before playing.", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { perform("Inspecting changes") { val req = request(); pending = PendingFix(provider, req, provider.preview(req)); "Preview ready" } }, enabled = busy == null && previewBlocker == null) { Text("Preview") }
                    }
                }
            }
            if (providerId != "steamless" && recentImports.isNotEmpty()) {
                item { Text("Recent tool imports", style = MaterialTheme.typography.titleMedium) }
                items(recentImports, key = { it.directory.absolutePath }) { recent ->
                    HubCard(recent.sourceName, java.text.DateFormat.getDateTimeInstance().format(java.util.Date(recent.importedAt))) {
                        TextButton(onClick = { perform("Selecting recent import") {
                            recentStore.select(recent.directory)
                            payload = recent.directory
                            "Selected ${recent.sourceName}. Preview before applying."
                        } }, enabled = busy == null) { Text(if (payload == recent.directory) "Selected" else "Use this payload") }
                    }
                }
            }
            item {
                HubCard("DLC status", "Compare manifest depots with the game's installed DLC selection.") {
                    OutlinedButton(onClick = { perform("Checking DLC and depot status") {
                        val appId = selectedAppId()
                        val bundle = HubcapRepository.get(context).getBundle(appId)
                        val app = SteamService.getAppInfoOf(appId)
                        val installed = SteamService.getInstalledApp(appId)
                        val available = (bundle?.depots.orEmpty().mapNotNull { it.dlcAppId } + app?.depots.orEmpty().values.map { it.dlcAppId })
                            .filter { it > 0 }.distinct().sorted()
                        dlcStatus = DlcStatus(
                            bundle?.depots.orEmpty().map { "Depot ${it.depotId} · manifest ${it.manifestId}" + (it.dlcAppId?.let { dlcId -> " · DLC $dlcId" } ?: "") },
                            available, installed?.dlcDepots.orEmpty(), installed?.downloadedDepots.orEmpty(),
                        )
                        "DLC status loaded"
                    } }, enabled = busy == null) { Text("Check DLC status") }
                    dlcStatus?.let { details ->
                        Text("Manifest DLC IDs: ${details.availableIds.joinToString().ifBlank { "None reported" }}")
                        Text("Installed selected DLC IDs: ${details.installedIds.joinToString().ifBlank { "None" }}")
                        Text("Installed depots: ${details.installedDepots.joinToString().ifBlank { "None" }}")
                        details.manifestLines.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = { dlc = details.availableIds.joinToString(",") }, enabled = busy == null && details.availableIds.isNotEmpty()) { Text("Use manifest DLC IDs") }
                    }
                }
            }
            item {
                HubCard("Save and file backups", "Choose a confined root, then enter save or configuration folders relative to it.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("game" to "Game folder", "wine" to "Wine user data").forEach { (key, label) ->
                            FilterChip(selected = backupRoot == key, enabled = busy == null, onClick = {
                                backupRoot = key; backups = emptyList(); backupRootInfo = ""
                                saveFolders = if (key == "wine") "" else prefs.getString("saveFolders", "saves") ?: "saves"
                            }, label = { Text(label) })
                        }
                    }
                    TextButton(onClick = { perform("Inspecting backup root") {
                        val selected = backupTarget()
                        val folders = selected.root.listFiles().orEmpty().filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.map { it.name }.sorted()
                        backupRootInfo = "${selected.root.absolutePath}\nFolders: ${folders.joinToString().ifBlank { "None" }}"
                        "Backup root is ready"
                    } }, enabled = busy == null) { Text("Show root and folders") }
                    if (backupRootInfo.isNotBlank()) Text(backupRootInfo, style = MaterialTheme.typography.bodySmall)
                    if (backupRoot == "wine") Text("For example: xuser/AppData/Roaming. Linked folders are excluded.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(saveFolders, { saveFolders = it }, label = { Text("Folders to back up, separated by commas") }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { perform("Backing up files", false) {
                            val selected = backupTarget()
                            val backupId = service.saves.backup(selected, saveFolders.split(',').map { it.trim() }.filter { it.isNotEmpty() })
                            backups = service.saves.list(selected.gameId).filter { it.rootPath == selected.root.canonicalPath }
                            "Backup created: $backupId"
                        } }, enabled = busy == null && (if (backupRoot == "wine") game.wineUserRoot else game.root) != null && saveFolders.isNotBlank()) { Text("Create backup") }
                        OutlinedButton(onClick = { perform("Loading backups") { val selected = backupTarget(); backups = service.saves.list(selected.gameId).filter { it.rootPath == selected.root.canonicalPath }; "${backups.size} backups" } }, enabled = busy == null) { Text("List backups") }
                    }
                }
            }
            items(backups) { backup ->
                HubCard("Backup · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(backup.timestamp))}", "${backup.hashes.size} files · ${backup.folders.joinToString()}") {
                    OutlinedButton(onClick = { restoreBackup = backup.id }, enabled = busy == null) { Text("Restore backup") }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tool history", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { perform("Loading history") { history = service.journal.history(selectedAppId().toString()); "${history.size} recorded operations" } }, enabled = busy == null) { Text("Refresh") }
                }
            }
            items(history, key = { it.operationId }) { entry ->
                HubCard(entry.providerId, "${entry.state} · ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.timestamp))} · ${entry.entries.size} files") {
                    if (entry.note.isNotBlank()) Text(entry.note)
                    if (entry.state in listOf("APPLIED", "STALE", "PREPARED", "RECOVERY_REQUIRED", "ROLLING_BACK")) TextButton(onClick = { restoreOperation = entry.operationId }, enabled = busy == null) { Text(if (entry.state == "ROLLING_BACK") "Resume restore" else "Restore original files") }
                }
            }
        }
        // Keep feedback and cancellation reachable even when the tools list is scrolled.
        if (busy != null || status != null) Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (busy != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(busy!!, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                        if (canCancel) TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
                    }
                } else status?.let { message ->
                    Text(message, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
    if (chooseExecutable) AlertDialog(
        onDismissRequest = { chooseExecutable = false }, title = { Text("Choose executable") },
        text = { LazyColumn(Modifier.heightIn(max = 380.dp)) {
            items(game.executable.choices) { path ->
                TextButton(onClick = { executable = path; pending = null; chooseExecutable = false }) { Text(path) }
            }
        } }, confirmButton = {}, dismissButton = { TextButton(onClick = { chooseExecutable = false }) { Text("Close") } },
    )
    if (disableAutomaticSetup) AlertDialog(onDismissRequest = { disableAutomaticSetup = false },
        title = { Text("Restore GameNative changes?") },
        text = { Text("Restore the game files and setup files changed by automatic GameNative setup, then enable manual Ex fixes. Your saves are kept. Close the game first.") },
        confirmButton = { TextButton(onClick = {
            disableAutomaticSetup = false
            perform("Restoring GameNative setup", false) {
                GameNativeSetup.controller(context).setAutomatic(game.appId, false)
                automaticSetup = false
                pending = null
                "GameNative changes restored. Ex fixes are now available."
            }
        }) { Text("Restore and disable") } },
        dismissButton = { TextButton(onClick = { disableAutomaticSetup = false }) { Text("Cancel") } },
    )
    pending?.let { candidate ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(if (candidate.provider.id == "steamless") "Run Steamless on next launch?" else "Apply ${candidate.provider.displayName}?") }, text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(candidate.preview.warnings) { Text(it) }
                items(candidate.preview.conflicts) { Text("Conflict: $it", color = MaterialTheme.colorScheme.error) }
                item { Text("${candidate.preview.paths.size} files will change. Original files are backed up.") }
                items(candidate.preview.paths) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = {
            TextButton(enabled = candidate.preview.conflicts.isEmpty() && candidate.preview.paths.isNotEmpty(), onClick = {
                pending = null
                if (candidate.provider.id == "steamless") {
                    perform("Queuing Steamless", false) {
                        ExIntegration.queueSteamless(context, candidate.request.target.gameId.toInt(), candidate.request.options.getValue("executable"))
                        steamlessQueued = true
                        "Queued; launch game to run Steamless. Check history after launch for the result."
                    }
                } else {
                    perform("Applying fix and recording backup", false) {
                        val receipt = candidate.provider.apply(candidate.request)
                        history = service.journal.history(candidate.request.target.gameId)
                        "Applied ${receipt.paths.size} files. Restore is available in history."
                    }
                }
            }) { Text(if (candidate.provider.id == "steamless") "Run Steamless on next launch" else "Apply") }
        }, dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } })
    }
    val restoring = restoreBackup ?: restoreOperation
    if (restoring != null) AlertDialog(onDismissRequest = { restoreBackup = null; restoreOperation = null }, title = { Text("Restore files?") }, text = { Text("This replaces affected files with their backed up versions. Close the game first.") }, confirmButton = {
        TextButton(onClick = {
            val backup = restoreBackup
            val operation = restoreOperation
            restoreBackup = null; restoreOperation = null
            perform("Restoring files", false) {
                val selected = if (backup != null) backupTarget() else {
                    val entry = service.journal.history(selectedAppId().toString()).firstOrNull { it.operationId == operation }
                        ?: error("Operation not found")
                    val game = runCatching { target() }.getOrNull()
                    if (game != null && entry.rootPath == game.root.canonicalPath) game else {
                        val wine = wineTarget()
                        require(entry.rootPath == wine.root.canonicalPath) { "Operation belongs to a different backup root" }
                        wine
                    }
                }
                if (backup != null) service.saves.restore(selected, backup) else service.journal.rollback(selected, requireNotNull(operation))
                history = service.journal.history(selected.gameId)
                "Files restored"
            }
        }) { Text("Restore") }
    }, dismissButton = { TextButton(onClick = { restoreBackup = null; restoreOperation = null }) { Text("Cancel") } })
}
