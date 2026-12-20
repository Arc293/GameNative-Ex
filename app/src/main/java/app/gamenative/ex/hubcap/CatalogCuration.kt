package app.gamenative.ex.hubcap

import java.text.Normalizer
import java.util.Locale

/** Display policy is separate from source-page offsets and counts. */
internal object CatalogCuration {
    private val gameTypes = setOf("game", "demo", "mod", "rerelease")
    private val extras = Regex("\\b(soundtrack|art\\s?book|ost|music\\s+pack)\\b", RegexOption.IGNORE_CASE)

    fun visible(games: List<HubcapGame>, query: String = "", showOther: Boolean = false): List<HubcapGame> {
        val exactId = query.trim().toIntOrNull()
        val filtered = games.distinctBy { it.appId }.filter { showOther || it.appId == exactId || isGame(it) }
        val normalized = normalize(query)
        return if (normalized.isEmpty()) filtered else filtered.sortedBy { relevance(it, normalized, exactId) }
    }

    private fun isGame(game: HubcapGame): Boolean {
        val type = game.appType?.trim()?.lowercase(Locale.ROOT)?.takeUnless { it in setOf("", "unknown", "invalid") }
        if (game.parentAppId != null && type != "rerelease") return false
        if (game.storeUnavailable || (type != null && type !in gameTypes)) return false
        if (game.platforms.isNotEmpty() && "windows" !in game.platforms) return false
        // Metadata takes priority over name heuristics, so a genuine game is never
        // hidden just because its title contains an accessory word.
        return type != null || !extras.containsMatchIn(normalize(game.name))
    }

    private fun relevance(game: HubcapGame, query: String, exactId: Int?): Int {
        if (game.appId == exactId) return -1
        val name = normalize(game.name)
        return when {
            name == query -> 0
            name.startsWith(query) -> 1
            name.contains(" $query") -> 2
            query.split(' ').all { token -> name.split(' ').any { it.startsWith(token) } } -> 3
            name.contains(query) -> 4
            else -> 99
        }
    }

    private fun normalize(text: String): String = Normalizer.normalize(text.replace(Regex("[™®©℗℠]"), ""), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
