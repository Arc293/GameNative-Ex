package app.gamenative.ex.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.gamenative.ex.ExIntegration
import app.gamenative.ex.hubcap.HubcapGame
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.ex.hubcap.SteamCatalogMetadata
import app.gamenative.ex.hubcap.TokenStatus
import app.gamenative.ex.hubcap.at
import app.gamenative.service.SteamService
import app.gamenative.enums.AppType
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = HubcapRepository.get(application)
    internal val tokenStatus = repository.tokenStatus
    val registrations = repository.registrations
    private val uiPreferences = application.getSharedPreferences("steamidra-ui", 0)
    private val metadata = SteamCatalogMetadata(File(application.cacheDir, "steamidra-catalog-metadata.json"))
    private val mutableState = MutableStateFlow(CatalogState(showOtherEntries = uiPreferences.getBoolean("catalogShowOtherEntries", false)))
    val state = mutableState.asStateFlow()
    private var operation: Job? = null

    init {
        run("Checking Hubcap setup") {
            repository.checkTokenStatus()
            if (tokenStatus.value.at(System.currentTimeMillis()) is TokenStatus.Active) loadPage("", 0)
        }
    }

    private fun run(label: String, work: suspend () -> Unit) {
        if (operation?.isActive == true) return
        operation = viewModelScope.launch {
            mutableState.update { it.copy(busy = label, message = null) }
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(message = "Operation cancelled") }
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { it.copy(message = error.message ?: "Operation failed") }
            } finally {
                mutableState.update { it.copy(busy = null) }
            }
        }
    }

    private suspend fun loadPage(query: String, offset: Int) {
        if (query.trim().toIntOrNull() != null) {
            val games = enrich(repository.search(query.trim(), limit = CATALOG_PAGE_SIZE))
            mutableState.update { it.copy(games = games, total = games.size, offset = 0, query = query) }
            return
        }
        val page = repository.getLibrary(limit = CATALOG_PAGE_SIZE, offset = offset, search = query.trim().ifBlank { null })
        val games = enrich(page.games)
        mutableState.update { it.copy(games = games, total = page.total, offset = page.offset, query = query) }
    }

    private suspend fun enrich(games: List<HubcapGame>): List<HubcapGame> {
        val details = metadata.lookup(games.map { it.appId })
        return games.map { game ->
            val info = details[game.appId]
            val knownType = SteamService.getAppInfoOf(game.appId)?.type?.takeUnless { it == AppType.invalid }?.name
            game.copy(
                appType = info?.type ?: game.appType ?: knownType,
                parentAppId = info?.parentAppId ?: game.parentAppId,
                platforms = info?.platforms?.takeIf { it.isNotEmpty() } ?: game.platforms,
                storeUnavailable = info?.unavailable == true,
            )
        }
    }

    fun showOtherEntries(show: Boolean) {
        uiPreferences.edit().putBoolean("catalogShowOtherEntries", show).apply()
        // Reuses the current fetched page; changing this switch never queries Hubcap.
        mutableState.update { it.copy(showOtherEntries = show) }
    }

    fun search(query: String) = run("Loading catalog") { loadPage(query, 0) }
    fun page(offset: Int) = run("Loading catalog") { loadPage(state.value.query, offset.coerceAtLeast(0)) }
    fun clearKey() = run("Clearing Hubcap key") {
        repository.clearApiKey()
        mutableState.update { CatalogState(showOtherEntries = it.showOtherEntries, message = "API key cleared") }
    }

    fun tokenUpdated() = run("Refreshing catalog") {
        val query = state.value.query
        mutableState.update { it.copy(games = emptyList(), total = 0, offset = 0, quota = "", message = "Hubcap key verified and saved") }
        loadPage(query, 0)
    }

    fun quota() = run("Checking Hubcap quota") {
        val quota = repository.stats()
        mutableState.update {
            it.copy(quota = "${quota.tier ?: "Hubcap"} · ${quota.dailyUsage ?: "?"} / ${quota.dailyLimit ?: "?"} daily requests · " +
                when (quota.canMakeRequests) { true -> "Available"; false -> "Quota reached"; null -> "Availability unknown" })
        }
    }
    fun status(appId: Int) = run("Checking manifest status") {
        val status = repository.status(appId)
        mutableState.update { it.copy(message = "${status.status}: ${status.message}") }
    }
    fun importGame(game: HubcapGame, download: Boolean) = run(if (download) "Importing and queuing download" else "Importing manifests") {
        val bundle = repository.importGame(game.appId, game.name)
        ExIntegration.register(getApplication(), bundle)
        if (download) ExIntegration.download(getApplication(), game.appId)
        mutableState.update { it.copy(message = if (download) "Download queued. Track progress in GameNative Downloads." else "${game.name} registered in your library") }
    }
    fun download(appId: Int) = run("Queuing native download") {
        ExIntegration.download(getApplication(), appId)
        mutableState.update { it.copy(message = "Download queued. Track progress in GameNative Downloads.") }
    }
    fun refresh(appId: Int) = run("Refreshing manifests") {
        ExIntegration.refresh(getApplication(), appId)
        mutableState.update { it.copy(message = "Manifests refreshed") }
    }
    fun remove(appId: Int) = run("Removing registration") {
        repository.remove(appId)
        ExIntegration.registrationRemoved(appId)
    }
    fun cancel() { operation?.cancel() }
}
