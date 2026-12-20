package app.gamenative.ex.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import app.gamenative.PrefManager
import app.gamenative.utils.LocaleHelper
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.gamenative.ex.tools.SettingsTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ExSettingsTransfer() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("steamidra-ui", 0) }
    val scope = rememberCoroutineScope()
    var language by remember { mutableStateOf(prefs.getString("language", "english") ?: "english") }
    var folders by remember { mutableStateOf(prefs.getString("saveFolders", "saves") ?: "saves") }
    var downloadConcurrency by remember { mutableIntStateOf(PrefManager.concurrentGameDownloads) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun transfer(work: () -> String) {
        scope.launch {
            busy = true
            try { message = withContext(Dispatchers.IO) { work() } }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { message = error.message ?: "Settings transfer failed" }
            finally { busy = false }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) transfer {
            val values = mapOf(
                "language" to language, "saveFolders" to folders,
                "downloadConcurrency" to PrefManager.concurrentGameDownloads.toString(),
                "appTheme" to PrefManager.appTheme.name,
                "appLanguage" to PrefManager.appLanguage,
                "containerLanguage" to PrefManager.containerLanguage,
                "downloadOnWifiOnly" to PrefManager.downloadOnWifiOnly.toString(),
                "downloadSpeed" to PrefManager.downloadSpeed.toString(),
                "showHiddenGamesByDefault" to PrefManager.showHiddenGamesByDefault.toString(),
            )
            SettingsImportValidation.validate(values, LocaleHelper.getSupportedLanguageCodes().toSet())
            val json = SettingsTransfer.export(values)
            context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(json) } ?: error("Cannot write settings file")
            "Settings exported. API keys and login credentials are excluded."
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer {
            val json = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                val buffer = CharArray(65537)
                var size = 0
                while (size < buffer.size) {
                    val count = reader.read(buffer, size, buffer.size - size)
                    if (count < 0) break
                    size += count
                }
                require(size <= 65536) { "Settings file is too large" }
                String(buffer, 0, size)
            } ?: error("Cannot read settings file")
            val validated = SettingsImportValidation.validate(
                SettingsTransfer.import(json), LocaleHelper.getSupportedLanguageCodes().toSet(),
            )
            // All enum, language, boolean, range and relative-path checks complete above.
            val edit = prefs.edit()
            validated.toolLanguage?.let { edit.putString("language", it) }
            validated.saveFolders?.let { edit.putString("saveFolders", it) }
            check(edit.commit()) { "Cannot save imported settings" }
            validated.appTheme?.let { PrefManager.appTheme = it }
            validated.appLanguage?.let { PrefManager.appLanguage = it }
            validated.containerLanguage?.let { PrefManager.containerLanguage = it }
            validated.wifiOnly?.let { PrefManager.downloadOnWifiOnly = it }
            validated.downloadSpeed?.let { PrefManager.downloadSpeed = it }
            validated.showHidden?.let { PrefManager.showHiddenGamesByDefault = it }
            validated.downloadConcurrency?.let { PrefManager.concurrentGameDownloads = it }
            downloadConcurrency = PrefManager.concurrentGameDownloads
            validated.toolLanguage?.let { language = it }
            validated.saveFolders?.let { folders = it }
            "Settings imported. Restart the app to apply interface changes."
        }
    }
    HubCard("App and tool preferences", "Export theme, app and container languages, download preferences, hidden-game visibility, and tool settings. Credentials and storage paths stay on this device.") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Parallel game downloads")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..4).forEach { count ->
                    FilterChip(modifier = Modifier.semantics { contentDescription = "$count parallel game downloads" }, selected = downloadConcurrency == count, onClick = {
                        downloadConcurrency = count
                        PrefManager.concurrentGameDownloads = count
                    }, label = { Text(count.toString()) }, enabled = !busy)
                }
            }
            OutlinedTextField(language, { language = it }, label = { Text("Goldberg language") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(folders, { folders = it }, label = { Text("Default backup folders, separated by commas") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { transfer {
                SettingsImportValidation.validate(mapOf("language" to language, "saveFolders" to folders), LocaleHelper.getSupportedLanguageCodes().toSet())
                check(prefs.edit().putString("language", language).putString("saveFolders", folders).commit()) { "Cannot save preferences" }
                "Preferences saved"
            } }, enabled = !busy) { Text("Save preferences") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { export.launch("gamenative-ex-settings.json") }, enabled = !busy) { Text("Export settings") }
                OutlinedButton(onClick = { import.launch(arrayOf("application/json", "text/plain")) }, enabled = !busy) { Text("Import settings") }
            }
            if (busy) Text("Transferring settings…")
            message?.let { Text(it) }
        }
    }
}
