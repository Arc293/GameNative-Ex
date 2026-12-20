package app.gamenative.ex.tools

import java.io.Closeable

/** Retains the game's mutation lease for the Wine session, across activity recreation. */
object GameRuntimeLeases {
    private val active = mutableMapOf<Int, Closeable>()
    private val preparing = mutableSetOf<Int>()
    /** Reserve the gap between UI launch preparation and the Wine runtime acquiring its lease. */
    @Synchronized fun beginLaunch(appId: Int): Boolean {
        if (appId in preparing || appId in active || GameLocks.isLocked(appId.toString())) return false
        preparing += appId
        return true
    }
    @Synchronized fun isPreparing(appId: Int): Boolean = appId in preparing
    @Synchronized fun acquire(appId: Int) {
        if (active.containsKey(appId)) return
        active[appId] = GameLocks.tryAcquire(appId.toString()) ?: error("Game files are busy; finish the download, fix or restore first")
    }
    @Synchronized fun release(appId: Int) { preparing.remove(appId); active.remove(appId)?.close() }
    @Synchronized fun isActive(appId: Int): Boolean = active.containsKey(appId)
}
