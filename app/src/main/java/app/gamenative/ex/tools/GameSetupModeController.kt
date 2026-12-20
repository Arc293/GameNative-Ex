package app.gamenative.ex.tools

/** Separates the persisted choice from filesystem restoration; changes require the game's lease. */
class GameSetupModeController(
    private val read: (Int) -> Boolean?,
    private val write: (Int, Boolean) -> Unit,
    private val hasManualWork: (Int) -> Boolean,
    private val restoreAutomatic: (Int) -> Unit,
    private val prepareAutomatic: (Int) -> Unit = {},
    private val locks: GameMutationLock = GameLocks,
    private val isPreparing: (Int) -> Boolean = { false },
) {
    fun isAutomatic(appId: Int): Boolean {
        require(appId > 0)
        // Never let a new default overwrite already-applied manual work.
        val stored = read(appId)
        val manual = hasManualWork(appId)
        if (stored == null && manual) write(appId, false)
        return !manual && (stored ?: !manual)
    }
    fun setAutomatic(appId: Int, enabled: Boolean) = locks.withLock(appId.toString()) {
        require(appId > 0)
        check(!isPreparing(appId)) { "Close the game before changing its setup mode" }
        if (enabled) {
            check(!hasManualWork(appId)) { "Restore Ex fixes and cancel queued Steamless before enabling automatic setup" }
            prepareAutomatic(appId)
        } else if (isAutomatic(appId)) {
            restoreAutomatic(appId)
        }
        write(appId, enabled)
    }
    fun requireManual(appId: Int) {
        check(!isAutomatic(appId)) { "Turn off Automatic GameNative setup before applying Ex fixes" }
    }
}
