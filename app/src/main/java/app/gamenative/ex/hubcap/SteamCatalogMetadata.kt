package app.gamenative.ex.hubcap

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.buffer
import okio.source
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

@Serializable
internal data class CatalogAppMetadata(
    val type: String? = null,
    val parentAppId: Int? = null,
    val platforms: List<String> = emptyList(),
    val unavailable: Boolean = false,
)

internal class SteamCatalogMetadata(
    private val cacheFile: File? = null,
    private val endpoint: HttpUrl = "https://api.steampowered.com/IStoreBrowseService/GetItems/v1".toHttpUrl(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Entry(val metadata: CatalogAppMetadata, val expiresAt: Long)

    private val mutex = Mutex()
    private val cache = linkedMapOf<Int, Entry>()
    private var loaded = false
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookup(appIds: List<Int>): Map<Int, CatalogAppMetadata> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!loaded) { loadCache(); loaded = true }
            val now = clock()
            cache.entries.removeAll { it.value.expiresAt <= now || it.value.expiresAt > now + VALID_TTL }
            val ids = appIds.filter { it > 0 }.distinct()
            val result = linkedMapOf<Int, CatalogAppMetadata>()
            ids.forEach { id -> cache[id]?.let { result[id] = it.metadata } }
            val pending = ids.filterNot { result.containsKey(it) }
            for (batch in pending.chunked(50)) {
                coroutineContext.ensureActive()
                val fetched = try {
                    parse(fetch(batch), batch.toSet())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
                for (id in batch) {
                    val metadata = fetched[id] ?: CatalogAppMetadata()
                    result[id] = metadata
                    val known = metadata != CatalogAppMetadata()
                    cache.remove(id)
                    cache[id] = Entry(metadata, clock() + if (known) VALID_TTL else RETRY_TTL)
                }
                while (cache.size > MAX_ENTRIES) cache.remove(cache.keys.first())
            }
            if (pending.isNotEmpty()) saveCache()
            result
        }
    }

    private suspend fun fetch(ids: List<Int>): String {
        val payload = buildJsonObject {
            putJsonArray("ids") { ids.forEach { id -> add(buildJsonObject { put("appid", id) }) } }
            putJsonObject("context") { put("language", "english"); put("country_code", "US") }
            putJsonObject("data_request") { put("include_platforms", true); put("include_assets", false) }
        }
        val url = endpoint.newBuilder().addQueryParameter("input_json", payload.toString()).build()
        val call = http.newCall(Request.Builder().url(url).get().build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use {
                            if (!it.isSuccessful) throw IOException("Steam metadata lookup failed")
                            val body = it.body ?: throw IOException("Missing metadata body")
                            if (body.contentLength() > MAX_BYTES) throw IOException("Metadata body too large")
                            val source = body.source()
                            if (source.request(MAX_BYTES + 1L)) throw IOException("Metadata body too large")
                            source.readUtf8()
                        }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun parse(text: String, requested: Set<Int>): Map<Int, CatalogAppMetadata> {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return emptyMap()
        val response = root["response"] as? JsonObject ?: return emptyMap()
        val rows = response["store_items"] as? JsonArray ?: return emptyMap()
        return buildMap {
            for (row in rows) {
                val item = row as? JsonObject ?: continue
                val id = item["appid"].integer() ?: continue
                if (id !in requested) continue
                val code = item["type"].integer()
                val type = when (code) {
                    0 -> "game"
                    1 -> "application"
                    2, 4 -> "dlc"
                    3 -> "demo"
                    5 -> "advertising"
                    6 -> "mod"
                    7 -> "tool"
                    9, 10, 11, 12, 15 -> "video"
                    13 -> "music"
                    14 -> "rerelease"
                    else -> null
                }
                val parent = (item["related_items"] as? JsonObject)?.get("parent_appid").integer()?.takeIf { it > 0 }
                val platforms = item["platforms"] as? JsonObject
                val tags = buildList {
                    if (platforms?.get("windows").isTrue()) add("windows")
                    if (platforms?.get("mac").isTrue()) add("macos")
                    if (platforms?.get("steamos_linux").isTrue() || platforms?.get("linux").isTrue()) add("linux")
                }
                val name = item["name"]
                val blankName = name == null || name == JsonNull || (name is JsonPrimitive && name.isString && name.content.isBlank())
                val missingType = item["type"] == null || item["type"] == JsonNull
                put(id, CatalogAppMetadata(type, parent, tags, blankName && missingType))
            }
        }
    }

    private fun JsonElement?.integer(): Int? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
    private fun JsonElement?.isTrue(): Boolean = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

    private fun loadCache() {
        val file = cacheFile ?: return
        try {
            if (!file.isFile || file.length() > MAX_BYTES) return
            val bytes = file.source().buffer().use {
                if (it.request(MAX_BYTES + 1L)) return
                it.readByteArray()
            }
            val entries = json.decodeFromString<Map<Int, Entry>>(bytes.toString(Charsets.UTF_8))
            val now = clock()
            entries.entries.filter { it.key > 0 && it.value.expiresAt > now && it.value.expiresAt <= now + VALID_TTL }
                .takeLast(MAX_ENTRIES).forEach { cache[it.key] = it.value }
        } catch (_: Exception) { /* A damaged optional cache must not block the catalog. */ }
    }

    private fun saveCache() {
        val file = cacheFile ?: return
        try {
            val text = json.encodeToString(cache)
            if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return
            file.parentFile?.mkdirs()
            file.writeText(text)
        } catch (_: Exception) { /* Metadata is still usable when storage is unavailable. */ }
    }

    private companion object {
        const val MAX_ENTRIES = 2000
        const val MAX_BYTES = 1024 * 1024
        const val VALID_TTL = 24 * 60 * 60 * 1000L
        const val RETRY_TTL = 5 * 60 * 1000L
        val http = OkHttpClient.Builder()
            .callTimeout(8, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
}
