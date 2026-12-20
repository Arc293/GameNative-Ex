package app.gamenative.ex.hubcap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val DAY_MS = 86_400_000L

internal fun normalizeTokenInput(raw: String): String =
    raw.trim().trim('"', '\'').replaceFirst(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "")
        .trim().trim('"', '\'').trim()

internal sealed interface TokenStatus {
    data object Missing : TokenStatus
    data object Checking : TokenStatus
    data class Expired(val reason: String) : TokenStatus
    data class Active(val deadline: Long, val estimated: Boolean) : TokenStatus {
        fun remaining(now: Long): String {
            val minutes = (deadline - now - 1) / 60_000 + 1
            val days = minutes / 1440
            val hours = minutes / 60 % 24
            val time = if (days > 0) "${days}d ${hours}h" else "${hours}h ${minutes % 60}m"
            return if (estimated) "Hubcap · about $time left" else "Hubcap · $time left"
        }
    }
}

internal fun TokenStatus.at(now: Long): TokenStatus =
    if (this is TokenStatus.Active && deadline <= now) {
        TokenStatus.Expired("Hubcap API key expired. Renew it via Discord.")
    } else this

/** Only timing metadata is observable. The encrypted file's timestamp also dates pre-upgrade keys. */
internal interface TokenStorage {
    fun read(): String?
    fun save(key: String)
    val savedAt: Long
    var serverExpiry: Long?
}

internal class HubcapTokens(
    private val storage: TokenStorage,
    private val verify: suspend (String) -> HubcapUserStats,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val current = MutableStateFlow<TokenStatus>(TokenStatus.Checking)
    val status = current.asStateFlow()
    private var generation = 0L

    private fun activeStatus(): TokenStatus.Active {
        val server = storage.serverExpiry
        return TokenStatus.Active(server ?: (storage.savedAt + 7 * DAY_MS), server == null)
    }

    @Synchronized
    fun clear() {
        storage.save("")
        storage.serverExpiry = null
        generation++
        current.value = TokenStatus.Missing
    }

    suspend fun update(raw: String) {
        val key = normalizeTokenInput(raw)
        require(key.isNotBlank()) { "Paste or enter a Hubcap API key" }
        val version = synchronized(this) { generation }
        val stats = verify(key)
        synchronized(this) {
            check(version == generation) { "Hubcap settings changed. Try again." }
            val same = try { storage.read() == key } catch (_: HubcapException) { false }
            val expiry = stats.expiresAtMillis ?: if (same) storage.serverExpiry else null
            if ((expiry != null && expiry <= now()) || (same && expiry == null && activeStatus().deadline <= now())) {
                throw HubcapException("This API key has expired. Copy a new key from Hubcap.")
            }
            if (!same) storage.save(key)
            storage.serverExpiry = expiry
            generation++
            current.value = activeStatus()
        }
    }

    suspend fun check() {
        synchronized(this) {
            val key = try { storage.read() } catch (_: HubcapException) {
                current.value = TokenStatus.Expired("Cannot unlock the saved Hubcap key. Enter it again.")
                return
            }
            if (key.isNullOrBlank()) {
                current.value = TokenStatus.Missing
                return
            }
            if (current.value !is TokenStatus.Expired) current.value = activeStatus()
        }
        try {
            stats()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: HubcapException) {
            // Rejections are handled by request(). Network and quota errors leave the timer intact.
        }
    }

    suspend fun stats(): HubcapUserStats = request { verify(it) }

    suspend fun <T> request(call: suspend (String) -> T): T {
        val (key, version) = synchronized(this) {
            val key = storage.read() ?: throw HubcapException("Add your Hubcap API key in Settings")
            key to generation
        }
        try {
            val result = call(key)
            if (result is HubcapUserStats) synchronized(this) {
                if (version == generation) {
                    result.expiresAtMillis?.let { storage.serverExpiry = it }
                    current.value = activeStatus()
                }
            }
            return result
        } catch (error: HubcapAuthException) {
            synchronized(this) {
                if (version == generation) current.value = TokenStatus.Expired(error.message ?: "Hubcap rejected the saved API key.")
            }
            throw error
        }
    }
}
