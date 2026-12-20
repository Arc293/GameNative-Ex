package app.gamenative.ex.hubcap

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HubcapBundleCacheTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun bundle(gid: String = "123") = ManifestBundle(1030300, "Silksong", listOf(
        HubcapDepot(1030303, gid, "ab".repeat(32), "/private/manifest"),
    ))

    @Test fun reusesBundleAcrossInstancesWithoutAnotherProviderRequest() = runBlocking {
        val root = temporary.newFolder()
        var requests = 0
        val first = HubcapBundleCache(root) { }
        assertEquals("123", first.getOrFetch(1030300, false, { null }) { requests++; bundle() }.depots.single().manifestId)
        val restarted = HubcapBundleCache(root) { }
        assertEquals("123", restarted.getOrFetch(1030300, false, { null }) { requests++; bundle("456") }.depots.single().manifestId)
        assertEquals(1, requests)
    }

    @Test fun refreshPublishesNewVersionAndFailedRefreshRetainsOldSnapshot() = runBlocking {
        val cache = HubcapBundleCache(temporary.newFolder()) { }
        cache.getOrFetch(1030300, false, { null }) { bundle() }
        try { cache.getOrFetch(1030300, true, { null }) { error("offline") }; fail("refresh should fail") }
        catch (_: IllegalStateException) { }
        assertEquals("123", cache.getOrFetch(1030300, false, { null }) { error("must not fetch") }.depots.single().manifestId)
        assertEquals("456", cache.getOrFetch(1030300, true, { null }) { bundle("456") }.depots.single().manifestId)
    }

    @Test fun registeredBundleCanBeReusedWithoutFetchingOrChangingIt() = runBlocking {
        val root = temporary.newFolder()
        val registered = bundle()
        val result = HubcapBundleCache(root) { }.getOrFetch(1030300, false, { registered }) { error("must not fetch") }
        assertSame(registered, result)
        assertEquals("123", registered.depots.single().manifestId)
    }

    @Test fun corruptedCachedSelectionDoesNotExposeKeysOrSpendQuota() = runBlocking {
        val root = temporary.newFolder()
        File(root, "1030300.json").writeText("secret-depot-key")
        try {
            HubcapBundleCache(root) { }.getOrFetch(1030300, false, { null }) { error("must not fetch") }
            fail("corrupt cache must be rejected")
        } catch (error: HubcapException) {
            assertFalse(error.message.orEmpty().contains("secret-depot-key"))
        }
    }

    @Test fun simultaneousDiscoverySharesOneProviderRequest() = runBlocking {
        val cache = HubcapBundleCache(temporary.newFolder()) { }
        val fetching = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val first = async {
            cache.getOrFetch(1030300, false, { null }) {
                requests++
                fetching.complete(Unit)
                release.await()
                bundle()
            }
        }
        fetching.await()
        val second = async {
            cache.getOrFetch(1030300, false, { null }) { requests++; bundle("456") }
        }
        release.complete(Unit)
        assertEquals(first.await().depots.single().manifestId, second.await().depots.single().manifestId)
        assertEquals(1, requests)
    }

    @Test fun relativeSymlinkTargetsMayClimbOnlyInsideDepotRoot() {
        HubcapDepotPath.validateLink("bin/game", "../lib/game")
        HubcapDepotPath.validateLink("lib/links/current", "../game")
        for ((path, target) in listOf("game" to "../outside", "bin/game" to "../../outside", "bin/game" to "/outside", "bin/game" to "C:\\outside")) {
            try { HubcapDepotPath.validateLink(path, target); fail("Expected unsafe link rejection") }
            catch (_: HubcapException) { }
        }
    }
}
