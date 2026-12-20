package app.gamenative.ex

import android.content.Context
import app.gamenative.ex.tools.GameLocks

/** A manual setup leaves game files untouched. A busy game blocks automatic setup. */
internal suspend fun prepareLaunch(context: Context, gameId: Int, setup: suspend () -> Unit): Boolean {
    if (!GameNativeSetup.isAutomatic(context, gameId)) return true
    val lease = GameLocks.tryAcquire(gameId.toString()) ?: return false
    try {
        val capture = GameNativeSetup.begin(context, gameId)
        try {
            setup()
        } finally {
            capture?.finish()
        }
    } finally {
        lease.close()
    }
    return true
}
