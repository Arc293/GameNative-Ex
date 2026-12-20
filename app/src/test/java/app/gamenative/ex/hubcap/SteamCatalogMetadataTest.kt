package app.gamenative.ex.hubcap

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.SocketPolicy
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SteamCatalogMetadataTest {
    private lateinit var server: MockWebServer
    private var now = 1_000_000L
    @Before fun setup() { server = MockWebServer(); server.start() }
    @After fun close() { server.shutdown() }
    private fun client(file: File? = null) = SteamCatalogMetadata(file, server.url("/GetItems/v1")) { now }
    private fun rows(body: String) { server.enqueue(MockResponse().setBody("""{"response":{"store_items":[$body]}}""")) }

    @Test fun mapsTypesParentsPlatformsAndRequestShape() = runBlocking {
        val types = mapOf(0 to "game", 1 to "application", 2 to "dlc", 3 to "demo", 4 to "dlc", 5 to "advertising", 6 to "mod", 7 to "tool", 9 to "video", 10 to "video", 11 to "video", 12 to "video", 13 to "music", 14 to "rerelease", 15 to "video")
        rows(types.keys.joinToString(",") { """{"appid":${it + 100},"type":$it,"name":"Title","related_items":{"parent_appid":42},"platforms":{"windows":true,"mac":true,"steamos_linux":true}}""" })
        val result = client().lookup(types.keys.map { it + 100 })
        types.forEach { (code, type) ->
            assertEquals(type, result[code + 100]!!.type)
            assertEquals(42, result[code + 100]!!.parentAppId)
            assertEquals(listOf("windows", "macos", "linux"), result[code + 100]!!.platforms)
        }
        val request = server.takeRequest()
        assertNull(request.getHeader("Authorization"))
        val input = Json.parseToJsonElement(request.requestUrl!!.queryParameter("input_json")!!).jsonObject
        assertEquals("english", input["context"]!!.jsonObject["language"]!!.jsonPrimitive.content)
        assertEquals("US", input["context"]!!.jsonObject["country_code"]!!.jsonPrimitive.content)
        assertEquals(true, input["data_request"]!!.jsonObject["include_platforms"]!!.jsonPrimitive.boolean)
        assertEquals(false, input["data_request"]!!.jsonObject["include_assets"]!!.jsonPrimitive.boolean)
    }

    @Test fun distinguishesMissingRowsFromExplicitBlankAndRejectsUnrequestedIds() = runBlocking {
        rows("""{"appid":1,"name":" "},{"appid":2,"name":"","type":0},{"appid":999,"type":2},{"appid":-1,"type":2}""")
        val result = client().lookup(listOf(1, 2, 3, -1, 0, 1))
        assertEquals(setOf(1, 2, 3), result.keys)
        assertTrue(result[1]!!.unavailable)
        assertFalse(result[2]!!.unavailable)
        assertEquals("game", result[2]!!.type)
        assertEquals(CatalogAppMetadata(), result[3])
    }

    @Test fun persistsMetadataAndAvoidsSecondRequestUntilDailyExpiry() = runBlocking {
        val file = File.createTempFile("steam-metadata", ".json")
        try {
            rows("""{"appid":1,"type":14,"name":"Title"}""")
            val first = client(file).lookup(listOf(1))
            assertEquals(first, client(file).lookup(listOf(1)))
            assertEquals(1, server.requestCount)
            now += 24 * 60 * 60 * 1000L + 1
            rows("""{"appid":1,"type":0}""")
            assertEquals("game", client(file).lookup(listOf(1))[1]!!.type)
            assertEquals(2, server.requestCount)
        } finally { file.delete() }
    }

    @Test fun retriesMissingOrMalformedResponsesAfterShortExpiry() = runBlocking {
        val client = client()
        server.enqueue(MockResponse().setBody("<html>bad</html>"))
        assertEquals(CatalogAppMetadata(), client.lookup(listOf(1))[1])
        assertEquals(CatalogAppMetadata(), client.lookup(listOf(1))[1])
        assertEquals(1, server.requestCount)
        now += 5 * 60 * 1000L + 1
        rows("")
        assertEquals(CatalogAppMetadata(), client.lookup(listOf(1))[1])
        now += 5 * 60 * 1000L + 1
        rows("""{"appid":1,"type":0}""")
        assertEquals("game", client.lookup(listOf(1))[1]!!.type)
    }

    @Test fun toleratesCorruptCacheAndFailedCacheWrites() = runBlocking {
        val file = File.createTempFile("steam-corrupt", ".json")
        try {
            file.writeText("broken")
            rows("""{"appid":1,"type":0}""")
            assertEquals("game", client(file).lookup(listOf(1))[1]!!.type)
            rows("""{"appid":2,"type":0}""")
            assertEquals("game", client(file.parentFile).lookup(listOf(2))[2]!!.type)
        } finally { file.delete() }
    }

    @Test fun batchesAtMostFiftyAndBoundsResponse() = runBlocking {
        rows((1..50).joinToString(",") { """{"appid":$it,"type":0}""" })
        rows("""{"appid":51,"type":0}""")
        assertEquals(51, client().lookup((1..51).toList()).size)
        assertEquals(2, server.requestCount)
        val request = Json.parseToJsonElement(server.takeRequest().requestUrl!!.queryParameter("input_json")!!).jsonObject
        assertEquals(50, request["ids"]!!.jsonArray.size)
        server.enqueue(MockResponse().setBody("x".repeat(1024 * 1024 + 1)))
        assertEquals(CatalogAppMetadata(), client().lookup(listOf(52))[52])
    }

    @Test fun capsPersistedCacheAtTwoThousandEntries() = runBlocking {
        val file = File.createTempFile("steam-bounded", ".json")
        try {
            (1..2001).toList().chunked(50).forEach { batch ->
                rows(batch.joinToString(",") { """{"appid":$it,"type":0}""" })
            }
            val client = client(file)
            assertEquals(2001, client.lookup((1..2001).toList()).size)
            assertTrue(file.length() <= 1024 * 1024)
            assertEquals(2000, Json.parseToJsonElement(file.readText()).jsonObject.size)
            rows("""{"appid":1,"type":3}""")
            assertEquals("demo", client.lookup(listOf(1))[1]!!.type)
        } finally { file.delete() }
    }

    @Test fun cancellationPropagatesAndDoesNotCacheAFailure() = runBlocking {
        val client = client()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val request = async { client.lookup(listOf(1)) }
        assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) })
        request.cancel()
        withTimeout(1000) { request.join() }
        assertTrue(request.isCancelled)
        rows("""{"appid":1,"type":0}""")
        assertEquals("game", client.lookup(listOf(1))[1]!!.type)
    }

    @Test fun malformedFieldsDoNotBecomeUnavailableAndHttpFailuresStayUnknown() = runBlocking {
        rows("""{"appid":1,"type":{},"name":{}},{"appid":"2","type":2},{"appid":3,"type":99,"name":"Title","related_items":{"parent_appid":-1}}""")
        val result = client().lookup(listOf(1, 2, 3))
        assertEquals(CatalogAppMetadata(), result[1])
        assertEquals(CatalogAppMetadata(), result[2])
        assertEquals(CatalogAppMetadata(), result[3])
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(CatalogAppMetadata(), client().lookup(listOf(4))[4])
    }

}
