package app.gamenative.ex.clean

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Once accepted, stopping/restarting and its durable transition outlive a UI caller. */
internal object CleanCommandCompletion {
    suspend fun <T> finish(action: suspend () -> T): T = withContext(NonCancellable) { action() }
}
