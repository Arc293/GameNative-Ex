package app.gamenative.ex.tools

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CrakFilesCatalogTest {
    @Test fun downloadedFileIsPassedToImporterAndTemporaryDirectoryIsCleaned() = fixture { catalog, cache ->
        val result = catalog.withDownloadedArchive(CrakDownload("https://pixeldrain.com/u/abc123", "fix.zip"), cache) { archive ->
            assertTrue("Importer must receive a regular file", archive.isFile)
            assertEquals("fixture archive", archive.readText())
            assertEquals("fix.zip", archive.name)
            "imported"
        }
        assertEquals("imported", result)
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun importerFailureCleansArchiveAndPreservesOtherCacheFiles() = fixture { catalog, cache ->
        File(cache, "keep").writeText("unrelated")
        val failure = runCatching {
            catalog.withDownloadedArchive(CrakDownload("https://pixeldrain.com/u/abc123"), cache) {
                error("fixture import failure")
            }
        }.exceptionOrNull()
        assertEquals("fixture import failure", failure?.message)
        assertEquals(listOf("keep"), cache.listFiles()!!.map { it.name })
    }

    @Test fun unsupportedHostAndUnsafeFilenameCannotEscapeCache() = fixture { catalog, cache ->
        listOf(CrakDownload("https://other.example/abc"), CrakDownload("https://pixeldrain.com/u/abc", "../escape.zip")).forEach { fix ->
            assertTrue(runCatching { catalog.withDownloadedArchive(fix, cache) { error("Must not import") } }.isFailure)
            assertTrue(cache.listFiles()!!.isEmpty())
        }
    }

    @Test fun failedDownloadDoesNotCallImporterAndLeavesNoTemporaryFiles() = fixture { catalog, cache ->
        var imported = false
        val failure = runCatching {
            catalog.withDownloadedArchive(CrakDownload("https://pixeldrain.com/u/missing"), cache) { imported = true }
        }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("HTTP 404"))
        assertFalse(imported)
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    private fun fixture(test: (CrakFilesCatalog, File) -> Unit) {
        val root = Files.createTempDirectory("crakfiles-test").toFile()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/api/file/abc123") MockResponse().setBody("fixture archive")
                else MockResponse().setResponseCode(404)
        }
        server.start()
        try { test(CrakFilesCatalog { id -> server.url("/api/file/$id").toString() }, root) }
        finally { server.shutdown(); root.deleteRecursively() }
    }
}
