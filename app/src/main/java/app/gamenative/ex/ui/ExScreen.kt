package app.gamenative.ex.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun ExScreen(
    onBack: () -> Unit,
    onOpenGame: (Int) -> Unit,
    initialGameId: Int? = null,
    model: ExViewModel = viewModel(),
) {
    val state by model.state.collectAsStateWithLifecycle()
    val registered by model.registrations.collectAsStateWithLifecycle(emptyList())
    var tab by rememberSaveable { mutableIntStateOf(if (initialGameId != null) 2 else 0) }
    var gameId by rememberSaveable { mutableStateOf(initialGameId) }
    var query by rememberSaveable { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var cleanGame by remember { mutableStateOf<app.gamenative.ex.clean.CleanGame?>(null) }
    var cleanSource by remember { mutableStateOf(app.gamenative.ex.clean.CleanSource.STEAM) }
    var removeId by remember { mutableStateOf<Int?>(null) }
    val busy = state.busy != null
    BackHandler(onBack = onBack)
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("GameNative-Ex", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = onBack) { Text("Back") }
            }
            Text("Your catalog. GameNative performance.", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Catalog", "Registered", "Tools", "Settings", "Clean files").forEachIndexed { index, label ->
                    FilterChip(selected = tab == index, onClick = { tab = index }, label = { Text(label) })
                }
            }
            state.busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(it, modifier = Modifier.weight(1f))
                    TextButton(onClick = model::cancel) { Text("Cancel") }
                }
            }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            when (tab) {
                0 -> {
                    if (!state.hasKey) {
                        Text("Connect your Hubcap API key to browse and import manifests.")
                        Button(onClick = { tab = 3 }) { Text("Set up Hubcap") }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f), label = { Text("Game name or Steam app ID") }, singleLine = true)
                            Button(onClick = { model.search(query) }, enabled = !busy) { Text("Search") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = state.showOtherEntries, onCheckedChange = model::showOtherEntries,
                                modifier = Modifier.semantics { contentDescription = "Show DLC and other entries" })
                            Text("Show DLC and other entries", style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("${state.visibleGames.size} shown · ${state.hiddenCount} hidden on this page")
                                Text("API entries ${state.offset + if (state.games.isEmpty()) 0 else 1}–${state.offset + state.games.size} of ${state.total}", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = model::quota, enabled = !busy) { Text("Quota") }
                        }
                        if (state.quota.isNotBlank()) Text(state.quota, style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (state.visibleGames.isEmpty() && !busy) item { Text(if (state.hiddenCount > 0) "No games on this page. Show DLC and other entries, go to the next page, or search by app ID." else "No games found. Try another name or app ID.") }
                            items(state.visibleGames, key = { it.appId }) { game ->
                                HubCard(game.name, "Steam ${game.appId} · ${if (game.manifestAvailable) "Manifest available" else "No manifest"}", appId = game.appId) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { model.importGame(game, false) }, enabled = !busy && game.manifestAvailable) { Text("Import") }
                                        OutlinedButton(onClick = { model.importGame(game, true) }, enabled = !busy && game.manifestAvailable) { Text("Import & download") }
                                        TextButton(onClick = { cleanGame = app.gamenative.ex.clean.CleanGame(game.appId, game.name); cleanSource = app.gamenative.ex.clean.CleanSource.HUBCAP; tab = 4 }) { Text("Clean files") }
                                        TextButton(onClick = { model.status(game.appId) }, enabled = !busy) { Text("Status") }
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { model.page(state.offset - CATALOG_PAGE_SIZE) }, enabled = !busy && state.offset > 0) { Text("Previous") }
                            TextButton(onClick = { model.page(state.offset + CATALOG_PAGE_SIZE) }, enabled = !busy && state.hasNext) { Text("Next") }
                        }
                    }
                }
                1 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { Text("Imported games also appear in the GameNative library. Downloads stay clean until you choose a fix.") }
                    if (registered.isEmpty()) item { Text("No registered games yet. Import a game from the catalog.") }
                    items(registered, key = { it.appId }) { game ->
                        HubCard(game.name, "Steam ${game.appId} · ${game.depotCount} depots", appId = game.appId) {
                            ExSourceSelector(game.appId)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { onOpenGame(game.appId) }) { Text("Open game") }
                                OutlinedButton(onClick = { model.download(game.appId) }, enabled = !busy) { Text("Download") }
                                TextButton(onClick = { cleanGame = app.gamenative.ex.clean.CleanGame(game.appId, game.name); cleanSource = app.gamenative.ex.clean.CleanSource.HUBCAP; tab = 4 }) { Text("Clean files") }
                                TextButton(onClick = { gameId = game.appId; tab = 2 }) { Text("Fixes") }
                                TextButton(onClick = { model.refresh(game.appId) }, enabled = !busy) { Text("Refresh") }
                                TextButton(onClick = { removeId = game.appId }, enabled = !busy) { Text("Remove") }
                            }
                        }
                    }
                }
                2 -> ExToolsScreen(initialGameId = gameId)
                4 -> CleanFilesScreen(initialGame = cleanGame, initialSource = cleanSource)
                3 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Text("Hubcap connection", style = MaterialTheme.typography.titleLarge) }
                    item { Text(if (state.hasKey) "API key stored securely on this device." else "Add your Hubcap API key. It is encrypted using Android Keystore.") }
                    item { OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("Hubcap API key") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, modifier = Modifier.fillMaxWidth()) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { model.saveKey(key) }, enabled = !busy && key.isNotBlank()) { Text("Save key") }
                            OutlinedButton(onClick = { model.saveKey("") }, enabled = !busy && state.hasKey) { Text("Clear key") }
                            TextButton(onClick = model::quota, enabled = !busy && state.hasKey) { Text("Check quota") }
                        }
                    }
                    if (state.quota.isNotBlank()) item { Text(state.quota) }
                    item { ExSettingsTransfer() }
                }
            }
        }
    }
    removeId?.let { id ->
        AlertDialog(onDismissRequest = { removeId = null }, title = { Text("Remove registration?") }, text = { Text("This removes the saved Hubcap registration for Steam $id. Installed game files remain on your device.") }, confirmButton = { TextButton(onClick = { model.remove(id); removeId = null }) { Text("Remove") } }, dismissButton = { TextButton(onClick = { removeId = null }) { Text("Cancel") } })
    }
}

@Composable
internal fun HubCard(title: String, subtitle: String, appId: Int? = null, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                appId?.let { ExGameArtwork(it, Modifier.width(104.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}
