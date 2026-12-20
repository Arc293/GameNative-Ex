package app.gamenative.ex.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.gamenative.ex.clean.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class CleanFilesState(
    val source: CleanSource = CleanSource.STEAM,
    val query: String = "",
    val games: List<CleanGame> = emptyList(),
    val game: CleanGame? = null,
    val branch: String = "public",
    val branches: List<String> = listOf("public"),
    val discovery: CleanDiscovery? = null,
    val selection: CleanSelection = CleanSelection(),
    val busy: String? = null,
    val starting: Boolean = false,
    val message: String? = null,
)

class CleanFilesViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = CleanDownloads.get(application)
    private val mutable = MutableStateFlow(CleanFilesState())
    internal val state = mutable.asStateFlow()
    private var operation: Job? = null
    private var generation = 0

    internal fun prefill(game: CleanGame?, source: CleanSource) {
        if (game == null) return
        reset(CleanFilesState(source = source, query = game.name, game = game))
    }
    internal fun source(source: CleanSource) { if (!mutable.value.starting) reset(CleanFilesState(source = source)) }
    internal fun query(query: String) { if (!mutable.value.starting) reset(mutable.value.copy(query = query, games = emptyList(), game = null, discovery = null, selection = CleanSelection())) }
    internal fun choose(game: CleanGame) { if (!mutable.value.starting) reset(mutable.value.copy(game = game, query = game.name, branch = "public", branches = listOf("public"), discovery = null, selection = CleanSelection())) }
    internal fun branch(branch: String) { if (!mutable.value.starting) reset(mutable.value.copy(branch = branch, discovery = null, selection = CleanSelection())) }
    internal fun toggle(depot: CleanDepot) { if (mutable.value.busy == null) mutable.value = mutable.value.copy(selection = mutable.value.selection.toggle(depot.depotId, depot.unavailableReason == null)) }
    internal fun cancel() { if (!mutable.value.starting) reset(mutable.value) }
    private fun reset(state: CleanFilesState) {
        generation++
        operation?.cancel()
        mutable.value = state.copy(busy = null, message = null)
    }
    private fun run(label: String, start: Boolean = false, block: suspend (CleanFilesState) -> CleanFilesState) {
        if (mutable.value.starting) return
        val snapshot = mutable.value
        operation?.cancel()
        val token = ++generation
        mutable.value = snapshot.copy(busy = label, starting = start, message = null)
        operation = viewModelScope.launch {
            try {
                val result = block(snapshot)
                if (token == generation) mutable.value = result.copy(busy = null, starting = false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (token == generation) mutable.value = mutable.value.copy(busy = null, starting = false, message = error.message ?: "Operation failed. Try again.")
            }
        }
    }
    internal fun search() = run("Finding games") { state ->
        val games = repository.search(state.source, state.query.trim())
        state.copy(games = games, message = if (games.isEmpty()) "No games found. Try a Steam app ID." else null)
    }
    internal fun discover(refresh: Boolean = false) = run(if (refresh) "Refreshing manifests" else "Loading depots") { state ->
        val game = requireNotNull(state.game) { "Choose a game first" }
        val discovery = repository.discover(state.source, game, state.branch, refresh)
        state.copy(discovery = discovery, game = discovery.game, branches = discovery.branches, branch = discovery.branch, selection = CleanSelection())
    }
    internal fun start(destination: String) = run("Starting download", start = true) { state ->
        withContext(Dispatchers.IO) {
            val application = getApplication<Application>()
            val selected = File(destination).canonicalFile
            listOfNotNull(application.getExternalFilesDir(null), application.filesDir).forEach { root ->
                val folder = File(root, "CleanFiles").canonicalFile
                if (selected == folder) {
                    require(root.isDirectory) { "Default storage is unavailable" }
                    require(folder.isDirectory || folder.mkdirs()) { "Cannot create the CleanFiles destination folder" }
                }
            }
        }
        repository.start(requireNotNull(state.discovery), state.selection.ids.toSet(), destination)
        state.copy(message = "Download queued. Track it in Clean files downloads.")
    }
}
