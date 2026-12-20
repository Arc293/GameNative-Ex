package app.gamenative.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SteamQrAuthPollerTest {
    @Test fun parentCoroutineCancellationIsNotRetriedAsAConnectionFailure() = runBlocking {
        var connected = true
        var calls = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            pollSteamQrApproval<String>(5f, { true }, poll = {
                calls++
                connected = false
                cancel()
                throw CancellationException("owner cancelled")
            }, pause = {}, isConnected = { connected })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(1, calls)
    }

    @Test fun resumesSamePollAfterConnectionCancellation() = runBlocking {
        var connected = true
        var calls = 0
        val waits = mutableListOf<Long>()
        val result = pollSteamQrApproval(5f, { true }, poll = {
            calls++
            if (calls == 1) {
                connected = false
                throw CancellationException("connection closed")
            }
            "approved"
        }, pause = {
            waits += it
            if (it == 250L) connected = true
        }, isConnected = { connected })
        assertEquals("approved", result)
        assertEquals(2, calls)
        assertEquals(listOf(5000L, 250L, 5000L), waits)
    }

    @Test fun cancellingWhileDisconnectedDoesNotPoll() = runBlocking {
        var active = true
        var calls = 0
        val result = pollSteamQrApproval(5f, { active }, { calls++; "approved" },
            pause = { active = false }, isConnected = { false })
        assertNull(result)
        assertEquals(0, calls)
    }

    @Test fun waitsFiveSecondsBeforeEachPollAndReturnsApprovalImmediately() = runBlocking {
        val events = mutableListOf<String>()
        var calls = 0
        val result = pollSteamQrApproval(5f, { true }, poll = {
            events += "poll"
            if (++calls == 2) "approved" else null
        }, pause = { events += "wait:$it" })
        assertEquals("approved", result)
        assertEquals(listOf("wait:5000", "poll", "wait:5000", "poll"), events)
    }

    @Test fun preservesFractionalSeconds() = runBlocking {
        var wait = 0L
        pollSteamQrApproval(2.5f, { true }, { "approved" }, { wait = it })
        assertEquals(2500L, wait)
    }

    @Test fun cancellationDuringDelayPreventsAnotherRequest() = runBlocking {
        var active = true
        var calls = 0
        val result = pollSteamQrApproval(5f, { active }, { calls++; "approved" }, { active = false })
        assertNull(result)
        assertEquals(0, calls)
    }

    @Test fun cancelledSessionCannotLogInFromALateResponse() = runBlocking {
        var active = true
        val result = pollSteamQrApproval(5f, { active }, { active = false; "approved" }, {})
        assertNull(result)
    }

    @Test fun cancellationExceptionPropagates() = runBlocking {
        val failure = runCatching {
            pollSteamQrApproval<String>(5f, { true }, { throw CancellationException("cancelled") }, {})
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test fun invalidIntervalsFailWithoutPolling() = runBlocking {
        for (interval in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            var calls = 0
            val failure = runCatching {
                pollSteamQrApproval(interval, { true }, { calls++; "approved" }, {})
            }.exceptionOrNull()
            assertTrue("interval=$interval", failure is IllegalArgumentException)
            assertEquals(0, calls)
        }
    }
}
