package app.gamenative.ex.clean

import org.junit.Assert.assertEquals
import org.junit.Test

class CleanFailureTest {
    @Test
    fun loginFailureKeepsActionableReason() {
        assertEquals(
            "Sign in to Steam before downloading",
            CleanFailure.reason("Sign in to Steam before downloading"),
        )
    }

    @Test
    fun unsafePathHasDifferentReasonFromUnsupportedSymlinks() {
        assertEquals(
            "Depot contains an unsafe path; download was stopped",
            CleanFailure.reason("unsafe symbolic link path"),
        )
    }
}
