package app.gamenative.ex.ui

import java.io.File
import java.nio.file.Files
import java.util.Properties
import org.junit.Assert.*
import org.junit.Test

class RecentToolImportsTest {
    private fun fixture(block: (File, File, File) -> Unit) {
        val root = Files.createTempDirectory("recent-tools-test").toFile()
        try { block(root, File(root, "staging").apply { mkdir() }, File(root, "recent.properties")) }
        finally { root.deleteRecursively() }
    }
    @Test fun roundTripRetainsSourceAndSelectionWithoutAbsolutePaths() = fixture { _, staging, storage ->
        val payload = File(staging, "payload").apply { mkdir() }
        val store = RecentToolImports(storage, staging)
        store.record(payload, "Goldberg.zip")
        val restored = RecentToolImports(storage, staging)
        assertEquals(payload.canonicalFile, restored.selected()?.canonicalFile)
        assertEquals("Goldberg.zip", restored.list().single().sourceName)
        assertTrue(restored.list().single().importedAt > 0)
        assertFalse(storage.readText().contains(staging.absolutePath))
        restored.select(null)
        assertNull(restored.selected())
        assertEquals(1, restored.list().size)
    }
    @Test fun rejectsOutsideRootAndSymlinkImports() = fixture { root, staging, storage ->
        val store = RecentToolImports(storage, staging)
        val outside = File(root, "outside").apply { mkdir() }
        assertThrows(IllegalArgumentException::class.java) { store.record(outside, "outside.zip") }
        val link = File(staging, "escape")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { store.record(link, "escape.zip") }
        assertThrows(IllegalArgumentException::class.java) { store.record(staging, "root.zip") }
    }
    @Test fun tamperedTraversalAndAbsoluteSelectionsAreDiscarded() = fixture { root, staging, storage ->
        File(root, "outside").mkdir()
        for (invalid in listOf("../outside", File(root, "outside").absolutePath, "safe/../../outside", "safe\\outside")) {
            Properties().apply {
                setProperty("0.path", invalid); setProperty("0.time", "1")
                setProperty("0.name", "Bad.zip"); setProperty("selected", invalid)
            }.also { props -> storage.outputStream().use { props.store(it, null) } }
            val store = RecentToolImports(storage, staging)
            assertTrue(store.list().isEmpty())
            assertNull(store.selected())
        }
    }
    @Test fun boundsHistoryAndDropsDeletedCacheEntries() = fixture { _, staging, storage ->
        val store = RecentToolImports(storage, staging)
        repeat(12) { index -> store.record(File(staging, "payload-$index").apply { mkdir() }, "$index.zip") }
        assertEquals(10, store.list().size)
        assertFalse(store.list().any { it.sourceName == "0.zip" || it.sourceName == "1.zip" })
        File(staging, "payload-11").deleteRecursively()
        assertNull(store.selected())
        assertEquals(9, store.list().size)
    }
    @Test fun rejectsPayloadReplacedBySymlinkAfterImport() = fixture { root, staging, storage ->
        val payload = File(staging, "payload").apply { mkdir() }
        val store = RecentToolImports(storage, staging)
        store.record(payload, "archive.zip")
        payload.delete()
        val outside = File(root, "outside").apply { mkdir() }
        Files.createSymbolicLink(payload.toPath(), outside.toPath())
        assertNull(store.selected())
        assertTrue(store.list().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { store.select(payload) }
    }
}
