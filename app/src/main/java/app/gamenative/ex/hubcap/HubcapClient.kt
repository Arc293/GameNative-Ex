package app.gamenative.ex.hubcap

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class HubcapClient(private val baseUrl: HttpUrl = "https://hubcapmanifest.com/api/v1/".toHttpUrl()) {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(90, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun library(key: String, limit: Int, offset: Int, search: String?): HubcapLibraryPage {
        require(limit in 1..100 && offset >= 0)
        val query = mapOf("limit" to "$limit", "offset" to "$offset", "sort_by" to "updated", "search" to search?.takeIf { it.isNotBlank() })
        val data = objectJson(key, "library", query)
        val games = parseGames(data["games"] ?: throw HubcapException("Hubcap library response is missing games"))
        return HubcapLibraryPage(games, data["total_count"].primitive()?.intOrNull ?: games.size, offset, limit)
    }

    suspend fun search(key: String, query: String, limit: Int): List<HubcapGame> {
        require(limit in 1..100 && query.length <= 300)
        val params = mapOf("q" to query, "limit" to "$limit", "appid" to "true".takeIf { query.toIntOrNull()?.let { it > 0 } == true })
        val data = requestJson(key, "search", params)
        return parseGames(if (data is JsonObject) data["results"] ?: throw HubcapException("Hubcap search response is missing results") else data)
    }

    suspend fun stats(key: String): HubcapUserStats {
        val data = objectJson(key, "user/stats")
        return HubcapUserStats(data["daily_usage"].primitive()?.longOrNull, data["daily_limit"].primitive()?.longOrNull,
            data["can_make_requests"].primitive()?.booleanOrNull, data["tier"].primitive()?.contentOrNull ?: data["plan"].primitive()?.contentOrNull,
            parseExpiryMillis(data))
    }

    private fun parseExpiryMillis(data: JsonObject): Long? =
        listOf("token_expires_at", "expires_at", "api_key_expires_at").firstNotNullOfOrNull { field ->
            val raw = data[field].primitive()?.contentOrNull ?: return@firstNotNullOfOrNull null
            raw.toLongOrNull()?.let { if (it in 0L..9_999_999_999L) it * 1000 else it }
                ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
        }

    suspend fun status(key: String, appId: Int): HubcapGameStatus {
        require(appId > 0)
        val data = objectJson(key, "status/$appId")
        return HubcapGameStatus(appId, data["status"].primitive()?.contentOrNull ?: "unknown", data["message"].primitive()?.contentOrNull.orEmpty().take(500))
    }

    suspend fun manifest(key: String, appId: Int): ByteArray {
        require(appId > 0)
        return request(key, "manifest/$appId", emptyMap(), HubcapArchive.MAX_DOWNLOAD_BYTES)
    }

    private suspend fun objectJson(key: String, path: String, query: Map<String, String?> = emptyMap()): JsonObject =
        requestJson(key, path, query) as? JsonObject ?: throw HubcapException("Hubcap returned an invalid JSON object")

    private suspend fun requestJson(key: String, path: String, query: Map<String, String?>): JsonElement {
        val bytes = request(key, path, query, 4 * 1024 * 1024)
        return try { json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) }
        catch (e: Exception) { throw HubcapException("Hubcap returned invalid JSON, possibly an HTML error page", e) }
    }

    private suspend fun request(key: String, path: String, query: Map<String, String?>, limit: Int): ByteArray {
        if (key.isBlank() || key.length > 4096 || key.any { it.code !in 33..126 }) throw HubcapException("Enter a valid Hubcap API key in Settings")
        val url = baseUrl.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) } }.build()
        val call = http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $key").header("User-Agent", "GameNative-Ex/1.0").build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(HubcapException("Cannot reach Hubcap. Check your connection and try again.", e))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (it.code == 401 || it.code == 403) throw HubcapAuthException()
                            if (!it.isSuccessful) throw HubcapException(when (it.code) {
                                404 -> "This title is not available on Hubcap."
                                429 -> "Hubcap request limit reached. Try again after your quota resets."
                                in 500..599 -> "Hubcap is temporarily unavailable (HTTP ${it.code})."
                                else -> "Hubcap request failed (HTTP ${it.code})."
                            })
                            val body = it.body
                            if (body.contentLength() > limit) throw HubcapException("Hubcap response is too large")
                            body.byteStream().use { stream ->
                                val output = ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val read = stream.read(buffer)
                                    if (read < 0) break
                                    if (output.size().toLong() + read > limit) throw HubcapException("Hubcap response is too large")
                                    output.write(buffer, 0, read)
                                }
                                output.toByteArray()
                            }
                        }
                    }
                    if (continuation.isActive) result.fold({ continuation.resume(it) }, { continuation.resumeWithException(if (it is HubcapException) it else HubcapException("Could not read Hubcap response", it)) })
                }
            })
        }
    }

    private fun parseGames(element: JsonElement): List<HubcapGame> {
        val items = element as? JsonArray ?: throw HubcapException("Hubcap returned an invalid game list")
        return items.map { value ->
            val item = value as? JsonObject ?: throw HubcapException("Hubcap returned an invalid game")
            val id = (item["game_id"] ?: item["appid"]).primitive()?.intOrNull?.takeIf { it > 0 } ?: throw HubcapException("Hubcap returned an invalid app ID")
            HubcapGame(id, (item["game_name"] ?: item["name"]).primitive()?.contentOrNull?.take(500) ?: "App $id",
                item["manifest_available"].primitive()?.booleanOrNull == true,
                (item["uploaded_date"] ?: item["last_updated"]).primitive()?.contentOrNull.orEmpty(), platforms(item),
                appType = (item["app_type"] ?: item["type"]).primitive()?.contentOrNull
                    ?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it in setOf("game", "demo", "mod", "rerelease", "dlc", "music", "soundtrack", "application", "software", "tool", "video", "advertising") },
                parentAppId = (item["parent_appid"] ?: item["parent_app_id"]).primitive()?.intOrNull?.takeIf { it > 0 })
        }
    }

    private fun platforms(item: JsonObject): List<String> {
        val values = mutableListOf<String>()
        listOf("platforms", "platform", "oslist", "os_list", "os").forEach { key ->
            when (val value = item[key]) {
                is JsonArray -> values += value.mapNotNull { it.primitive()?.contentOrNull }
                is JsonPrimitive -> values += value.content.split(',', '|')
                is JsonObject -> value.forEach { (platform, supported) ->
                    if (supported.primitive()?.booleanOrNull == true) values += platform
                }
                else -> Unit
            }
        }
        item.forEach { (key, value) -> if (value.primitive()?.contentOrNull?.lowercase() in listOf("true", "1", "yes")) values += key }
        return values.mapNotNull { when (it.trim().lowercase()) {
            "windows", "win", "win32", "win64" -> "windows"
            "macos", "mac", "osx", "os x", "macosx" -> "macos"
            "linux", "linux64", "linux32", "steamos", "steamos_linux" -> "linux"
            else -> null
        } }.distinct()
    }

    private fun JsonElement?.primitive(): JsonPrimitive? = this as? JsonPrimitive
}
