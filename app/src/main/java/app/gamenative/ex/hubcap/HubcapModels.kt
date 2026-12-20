package app.gamenative.ex.hubcap

import java.io.IOException
import kotlinx.serialization.Serializable

/** Messages are safe to display and never include credentials or provider response bodies. */
open class HubcapException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class HubcapAuthException : HubcapException("Hubcap API key expired or was rejected. Renew it via Discord.")

data class HubcapGame(
    val appId: Int,
    val name: String,
    val manifestAvailable: Boolean = false,
    val lastUpdated: String = "",
    val platforms: List<String> = emptyList(),
    val appType: String? = null,
    val parentAppId: Int? = null,
    val storeUnavailable: Boolean = false,
)

data class HubcapLibraryPage(val games: List<HubcapGame>, val total: Int, val offset: Int, val limit: Int)
data class HubcapGameStatus(val appId: Int, val status: String, val message: String)
data class HubcapUserStats(val dailyUsage: Long?, val dailyLimit: Long?, val canMakeRequests: Boolean?, val tier: String?, val expiresAtMillis: Long? = null)
data class HubcapRegistration(val appId: Int, val name: String, val registeredAt: Long, val depotCount: Int, val buildId: String?)

/** Secrets and private manifest paths must never be placed in settings exports. */
@Serializable
class HubcapDepot(
    val depotId: Int,
    val manifestId: String,
    val depotKeyHex: String,
    val manifestPath: String,
    val dlcAppId: Int? = null,
) {
    override fun toString(): String = "HubcapDepot(depotId=$depotId, manifestId=$manifestId)"
}

@Serializable
class ManifestBundle(
    val appId: Int,
    val name: String,
    val depots: List<HubcapDepot>,
    val buildId: String? = null,
    val registeredAt: Long = System.currentTimeMillis(),
)

internal data class HubcapParsedLua(val depots: List<HubcapDepot>, val buildId: String? = null)
