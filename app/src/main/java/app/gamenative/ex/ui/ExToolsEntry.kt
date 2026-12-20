package app.gamenative.ex.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
fun ExToolsScreen(initialGameId: Int? = null, allowGameChange: Boolean = true) {
    val context = LocalContext.current
    val loader = remember(context) { ToolGameContextLoader(context.applicationContext) }
    ToolsGameEntry(initialGameId, allowGameChange, loader::games, loader::load)
}

@Composable
internal fun ToolsGameEntry(
    initialGameId: Int?,
    allowGameChange: Boolean,
    loadGames: suspend () -> List<ToolGameChoice>,
    loadGame: suspend (Int) -> ToolGameContext,
) {
    var selectedId by rememberSaveable(initialGameId) { mutableStateOf(initialGameId) }
    var choosing by rememberSaveable(initialGameId) { mutableStateOf(initialGameId == null) }
    var search by rememberSaveable { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<ToolGameChoice>>(emptyList()) }
    var choiceError by remember { mutableStateOf<String?>(null) }
    var choicesLoading by remember { mutableStateOf(false) }
    var game by remember(selectedId) { mutableStateOf<ToolGameContext?>(null) }
    var error by remember(selectedId) { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(choosing, revision) {
        if (choosing) {
            choicesLoading = true
            choiceError = null
            try { choices = loadGames() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { choiceError = failure.message ?: "Could not load your games" }
            finally { choicesLoading = false }
        }
    }
    LaunchedEffect(selectedId, revision) {
        game = null
        error = null
        selectedId?.let { appId ->
            try { game = loadGame(appId) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Could not load game details" }
        }
    }
    when {
        selectedId == null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Choose a game to use fixes, DLC tools, backups and history.")
            Button(onClick = { choosing = true }) { Text("Choose game") }
        }
        error != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(error!!, color = MaterialTheme.colorScheme.onSurface)
            TextButton(onClick = { revision++ }) { Text("Retry game details") }
            if (allowGameChange) TextButton(onClick = { choosing = true }) { Text("Change game") }
        }
        game == null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("Loading game details…")
        }
        else -> key(selectedId, revision) {
            GameToolsContent(requireNotNull(game), if (allowGameChange) ({ choosing = true }) else null)
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Choose a game") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(search, { search = it }, label = { Text("Search your games") }, singleLine = true)
                if (choicesLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                choiceError?.let { Text(it) }
                val matches = choices.filter { search.isBlank() || it.name.contains(search, true) || it.appId.toString().contains(search) }
                if (!choicesLoading && matches.isEmpty()) Text("No games found. Install a Steam game or import a manifest from Catalog.")
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(matches, key = { it.appId }) { item ->
                        TextButton(onClick = { selectedId = item.appId; choosing = false }, modifier = Modifier.fillMaxWidth()) {
                            Text("${item.name} · ${item.appId}", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = { if (choiceError != null) TextButton(onClick = { revision++ }) { Text("Retry") } },
        dismissButton = { TextButton(onClick = { choosing = false }) { Text("Close") } },
    )
}
