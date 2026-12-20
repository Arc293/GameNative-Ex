package app.gamenative.service.download

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Cancellation requests stop, but handle/slot ownership lasts until native's terminal callback. */
internal object NativeRunLifetime {
    suspend fun run(
        completion: CompletableDeferred<Unit>,
        cancel: () -> Unit,
        release: () -> Unit,
        start: () -> Unit,
    ) {
        var started = false
        try {
            start()
            started = true
            completion.await()
        } finally {
            if (started && !completion.isCompleted) {
                cancel()
                withContext(NonCancellable) { runCatching { completion.await() } }
            }
            release()
        }
    }
}
