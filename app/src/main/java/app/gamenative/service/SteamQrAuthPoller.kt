package app.gamenative.service

import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil

internal suspend fun <T : Any> pollSteamQrApproval(
    intervalSeconds: Float,
    shouldContinue: () -> Boolean,
    poll: suspend () -> T?,
    pause: suspend (Long) -> Unit = { delay(it) },
    isConnected: () -> Boolean = { true },
): T? {
    require(intervalSeconds.isFinite() && intervalSeconds > 0) { "Invalid Steam QR polling interval" }
    val intervalMillis = ceil(intervalSeconds.toDouble() * 1000).toLong().coerceAtLeast(1)
    while (shouldContinue()) {
        while (shouldContinue() && !isConnected()) pause(250L)
        if (!shouldContinue()) return null
        pause(intervalMillis)
        if (!shouldContinue()) return null
        if (!isConnected()) continue
        val result = try {
            poll()
        } catch (e: CancellationException) {
            // A disconnected Steam client cancels its RPC futures, not this coroutine.
            // Keep the auth session so an already approved QR survives a CM switch.
            currentCoroutineContext().ensureActive()
            if (isConnected()) throw e
            continue
        }
        if (result != null) return result.takeIf { shouldContinue() }
    }
    return null
}
