package app.gamenative.ex.hubcap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HubcapTokensTest {
    private var time = 1_800_000_000_000L
    private val storage = object : TokenStorage {
        var key: String? = null
        override fun read() = key
        override fun save(key: String) {
            this.key = key.ifEmpty { null }
            savedAt = time
        }
        override var savedAt = 0L
        override var serverExpiry: Long? = null
    }
    private var expiry: Long? = null
    private var failure: Exception? = null
    private fun manager() = HubcapTokens(storage, { key ->
        failure?.let { throw it }
        if (key == "bad") throw HubcapAuthException()
        HubcapUserStats(null, null, null, null, expiry)
    }, { time })

    @Test fun missingAndClear() = runBlocking {
        val tokens = manager()
        tokens.check()
        assertEquals(TokenStatus.Missing, tokens.status.value)
        tokens.update("  BeArEr \"test-token\"  ")
        assertEquals("test-token", storage.key)
        tokens.clear()
        assertNull(storage.key)
        assertNull(storage.serverExpiry)
        assertEquals(TokenStatus.Missing, tokens.status.value)
    }

    @Test fun localTimerSurvivesRestartAndSameKeyVerification() = runBlocking {
        manager().update("old")
        val deadline = time + 7 * DAY_MS
        time += 6 * DAY_MS
        val tokens = manager()
        tokens.check()
        tokens.update("old")
        val active = tokens.status.value as TokenStatus.Active
        assertEquals(deadline, active.deadline)
        assertTrue(active.estimated)
        assertTrue(active.at(deadline - 1) is TokenStatus.Active)
        assertTrue(active.at(deadline) is TokenStatus.Expired)
        time = deadline
        assertTrue(runCatching { tokens.update("old") }.isFailure)
        tokens.update("new")
        assertEquals(time + 7 * DAY_MS, (tokens.status.value as TokenStatus.Active).deadline)
    }

    @Test fun failedRenewalCannotReplaceOrInvalidateWorkingKey() = runBlocking {
        val tokens = manager()
        tokens.update("working")
        val before = tokens.status.value
        assertTrue(runCatching { tokens.update("bad") }.exceptionOrNull() is HubcapAuthException)
        expiry = time - 1
        assertTrue(runCatching { tokens.update("stale") }.isFailure)
        assertEquals("working", storage.key)
        assertEquals(before, tokens.status.value)
    }

    @Test fun serverDeadlineWinsEvenWhenOffline() = runBlocking {
        expiry = time + 3_600_000
        manager().update("key")
        failure = HubcapException("offline")
        val tokens = manager()
        tokens.check()
        val active = tokens.status.value as TokenStatus.Active
        assertEquals(expiry, active.deadline)
        assertFalse(active.estimated)
        assertTrue(active.remaining(time).contains("1h"))
        assertTrue(active.at(time + 3_600_000) is TokenStatus.Expired)
    }

    @Test fun onlyAuthErrorsTriggerRenewal() = runBlocking {
        val tokens = manager()
        tokens.update("saved")
        runCatching { tokens.request<Unit> { throw HubcapException("quota") } }
        assertTrue(tokens.status.value is TokenStatus.Active)
        runCatching { tokens.request<Unit> { throw HubcapAuthException() } }
        assertTrue(tokens.status.value is TokenStatus.Expired)
        failure = CancellationException()
        assertTrue(runCatching { tokens.check() }.exceptionOrNull() is CancellationException)
    }

    @Test fun oldRequestsCannotInvalidateNewKey() = runBlocking {
        val tokens = manager()
        tokens.update("old")
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val job = launch {
            runCatching {
                tokens.request<Unit> {
                    started.complete(Unit)
                    resume.await()
                    throw HubcapAuthException()
                }
            }
        }
        started.await()
        tokens.update("new")
        resume.complete(Unit)
        job.join()
        assertTrue(tokens.status.value is TokenStatus.Active)
        assertEquals("new", storage.key)
    }
}
