package app.gamenative.ex.clean

import app.gamenative.service.download.NativeRunLifetime
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class NativeRunLifetimeTest {
    @Test
    fun cancellationRetainsHandleUntilLateCompletion() = runBlocking {
        val completed = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        var released = false
        val job = launch {
            NativeRunLifetime.run(completed, { cancelled = true }, { released = true }) {
                started.complete(Unit)
            }
        }
        started.await()
        job.cancel()
        yield()
        assertTrue(cancelled)
        assertFalse(released)
        assertFalse(job.isCompleted)
        completed.complete(Unit)
        job.join()
        assertTrue(released)
    }
}
