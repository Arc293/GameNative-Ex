package app.gamenative.service.download

/** Fixed per-game shares keep concurrent store engines within the selected tier's worker budget. */
internal object DownloadWorkerBudget {
    fun network(tier: Int, games: Int): Int = share(when (tier) { 8 -> 6; 16 -> 16; 24 -> 32; 32 -> 128; else -> 6 }, games)
    fun processing(tier: Int, cores: Int, games: Int): Int {
        val ratio = when (tier) { 8 -> 0.2; 16 -> 0.4; 24 -> 0.5; 32 -> 0.8; else -> 0.0 }
        return share((cores.coerceAtLeast(1) * ratio).toInt().coerceAtLeast(1), games)
    }
    private fun share(total: Int, games: Int): Int = (total / games.coerceIn(1, 4)).coerceAtLeast(1)
}
