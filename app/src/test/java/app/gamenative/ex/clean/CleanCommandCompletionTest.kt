package app.gamenative.ex.clean

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CleanCommandCompletionTest {
    @Test
    fun acceptedStopPublishesTerminalStateAfterCallerLeavesWhileNativeDrains() = runBlocking {
        val drain = CompletableDeferred<Unit>()
        val accepted = CompletableDeferred<Unit>()
        var status = CleanJobStatus.DOWNLOADING
        val caller = launch {
            CleanCommandCompletion.finish {
                accepted.complete(Unit)
                drain.await()
                status = CleanJobStatus.PAUSED
            }
        }
        accepted.await()
        caller.cancel()
        yield()
        assertEquals(CleanJobStatus.DOWNLOADING, status)
        assertFalse(caller.isCompleted)
        drain.complete(Unit)
        caller.join()
        assertEquals(CleanJobStatus.PAUSED, status)
    }
}
