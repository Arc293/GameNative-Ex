package app.gamenative.ex.hubcap

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HubcapClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: HubcapClient
    @Before fun setup() { server = MockWebServer(); server.start(); client = HubcapClient(server.url("/api/v1/")) }
    @After fun close() { server.shutdown() }
    @Test fun acceptsServerExpiryAliasesAndFormats() = runBlocking {
        for (body in listOf(
            """{"token_expires_at":1800000000}""",
            """{"expires_at":"1800000000000"}""",
            """{"api_key_expires_at":"2027-01-15T08:00:00Z"}""",
        )) {
            server.enqueue(MockResponse().setBody(body))
            assertEquals(1_800_000_000_000L, client.stats("test").expiresAtMillis)
        }
        server.enqueue(MockResponse().setBody("""{"expires_at":"unknown"}"""))
        assertNull(client.stats("test").expiresAtMillis)
    }

    @Test fun catalogAndManifestRejectionsAreDistinctFromQuotaErrors() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403))
        assertTrue(runCatching { client.library("key", 1, 0, null) }.exceptionOrNull() is HubcapAuthException)
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(runCatching { client.manifest("key", 1) }.exceptionOrNull() is HubcapAuthException)
        server.enqueue(MockResponse().setResponseCode(429))
        val error = runCatching { client.stats("key") }.exceptionOrNull()
        assertTrue(error is HubcapException && error !is HubcapAuthException)
    }

    @Test fun retainsCatalogTypeParentAndObjectPlatforms() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"games":[{"appid":20,"name":"Expansion","app_type":"DLC","parent_appid":"10","platforms":{"windows":true,"mac":false}}],"total_count":1}"""))
        val game = client.library("test-key",40,0,null).games.single()
        assertEquals("dlc",game.appType)
        assertEquals(10,game.parentAppId)
        assertEquals(listOf("windows"),game.platforms)
    }
    @Test fun sendsBearerAndDecodesLibraryAliases() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"games":[{"game_id":"10","game_name":"Game","manifest_available":true,"oslist":"win64,linux"}],"total_count":200}"""))
        val page = client.library("test-key", 50, 100, "query")
        assertEquals(200, page.total)
        assertEquals(listOf("windows", "linux"), page.games.single().platforms)
        val request = server.takeRequest()
        assertEquals("Bearer test-key", request.getHeader("Authorization"))
        assertEquals("100", request.requestUrl!!.queryParameter("offset"))
    }
    @Test fun searchesNumericAppIdAndArrayResponses() = runBlocking {
        server.enqueue(MockResponse().setBody("""[{"appid":10,"name":"Game"}]"""))
        assertEquals(10, client.search("key", "10", 50).single().appId)
        assertEquals("true", server.takeRequest().requestUrl!!.queryParameter("appid"))
    }
    @Test fun reportsRejectedCredentialWithoutProviderBody() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("secret-provider-content"))
        try { client.stats("key"); fail() } catch (e: HubcapException) { assertTrue(e.message!!.contains("API key")); assertFalse(e.message!!.contains("secret-provider")) }
    }
    @Test fun refusesRedirects() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/elsewhere")))
        try { client.stats("key"); fail() } catch (_: HubcapException) { assertEquals(1, server.requestCount) }
    }
    @Test fun rejectsHtmlSuccess() = runBlocking {
        server.enqueue(MockResponse().setBody("<html>challenge</html>"))
        try { client.stats("key"); fail() } catch (e: HubcapException) { assertTrue(e.message!!.contains("JSON")) }
    }
    @Test fun decodesQuotaWithoutAssumingMissingFields() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"daily_usage":2,"daily_limit":5,"can_make_requests":false,"tier":"basic"}"""))
        val stats = client.stats("key")
        assertEquals(2L, stats.dailyUsage); assertEquals(5L, stats.dailyLimit); assertEquals(false, stats.canMakeRequests)
    }
    @Test fun rejectsMalformedGameInsteadOfInventingAnAppId() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"games":[{"appid":"wrong"}]}"""))
        try { client.library("key", 50, 0, null); fail() } catch (_: HubcapException) { }
    }
}
