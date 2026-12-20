package app.gamenative.ex.ui

import app.gamenative.ex.hubcap.HubcapGame
import app.gamenative.ex.hubcap.CatalogCuration

data class CatalogState(
    val games: List<HubcapGame> = emptyList(),
    val offset: Int = 0,
    val total: Int = 0,
    val query: String = "",
    val showOtherEntries: Boolean = false,
    val hasKey: Boolean = false,
    val quota: String = "",
    val busy: String? = null,
    val message: String? = null,
) {
    val visibleGames: List<HubcapGame> get() = CatalogCuration.visible(games, query, showOtherEntries)
    val hiddenCount: Int get() = games.distinctBy { it.appId }.size - visibleGames.size
    val hasNext: Boolean get() = query.trim().toIntOrNull() == null && offset.toLong() + CATALOG_PAGE_SIZE < total
}

internal const val CATALOG_PAGE_SIZE = 40
