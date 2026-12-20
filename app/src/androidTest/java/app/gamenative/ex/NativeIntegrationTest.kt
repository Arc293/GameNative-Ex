package app.gamenative.ex

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.service.download.NativeSteamDownload
import app.gamenative.service.download.NativeSteamDownloadListener
import app.gamenative.ex.tools.ToolsService
import app.gamenative.utils.DepotManifestFiles
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import java.io.File
import java.nio.file.Files
import java.util.EnumSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Exercises the APK's actual ARM64 JNI libraries, rather than JVM substitutes. */
class NativeIntegrationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun suppliedManifestInstallsAndRecordsUnsignedBuildThroughJni() = withDirectory { root ->
        val gid = ULong.MAX_VALUE
        val manifest = manifest(root, gid)
        val install = File(root, "game").apply { mkdirs() }
        assertTrue(DepotManifestFiles.installedManifests(install.path).isEmpty())
        val result = download(install, manifest, gid)
        assertTrue(result.second, result.first)
        assertTrue(File(install, "empty.bin").isFile)
        assertEquals(mapOf(100 to gid), DepotManifestFiles.installedManifests(install.path))
        assertTrue(manifest.isFile)
    }

    @Test fun mismatchedSuppliedManifestDoesNotMarkDepotInstalled() = withDirectory { root ->
        val manifest = manifest(root, 555uL)
        val install = File(root, "game").apply { mkdirs() }
        val result = download(install, manifest, 999uL)
        assertFalse(result.first)
        assertTrue(result.second, result.second.contains("identity mismatch"))
        assertTrue(DepotManifestFiles.installedManifests(install.path).isEmpty())
    }

    @Test fun nativeArchiveImportExtractsPayload() = withDirectory { root ->
        val service = ToolsService(context)
        val archive = archive(root, "payload/steam_api64.dll")
        val imported = service.importArchive(archive, "")
        try { assertEquals("test payload", File(imported, "payload/steam_api64.dll").readText()) }
        finally { imported.deleteRecursively() }
    }

    @Test fun nativeArchiveImportRejectsTraversal() = withDirectory { root ->
        val archive = archive(root, "../escape.dll")
        try {
            ToolsService(context).importArchive(archive, "")
            fail("Unsafe archive must be rejected")
        } catch (_: IllegalArgumentException) { /* Expected path rejection. */ }
        assertFalse(File(context.cacheDir, "steamidra-tools/escape.dll").exists())
    }

    private fun download(install: File, manifest: File, gid: ULong): Pair<Boolean, String> {
        assertTrue("Native Steam downloader must load on this Android ABI", NativeSteamDownload.isAvailable())
        val plan = JSONObject().put("install_dir", install.path).put("fresh", true)
            .put("max_workers", 2).put("process_workers", 2)
            .put("servers", JSONArray().put(JSONObject().put("host", "unused.invalid").put("https_support", "mandatory")))
            .put("depots", JSONArray().put(JSONObject().put("depot_id", 100)
                .put("manifest_id", gid.toString()).put("depot_key_hex", "ab".repeat(32))
                .put("manifest_request_code", "0").put("supplied_manifest_path", manifest.path)))
        val finished = CountDownLatch(1)
        val result = AtomicReference<Pair<Boolean, String>>()
        val listener = object : NativeSteamDownloadListener {
            override fun onProgress(depotId: Int, depotDone: Long, depotTotal: Long, depotsDone: Int, depotsTotal: Int, verifying: Boolean) = Unit
            override fun refreshManifestRequestCode(depotId: Int, manifestId: Long): Long = 0
            override fun onComplete(success: Boolean, error: String, bytesWritten: Long, depotsCompleted: Int, depotsSkipped: Int) {
                result.set(success to error); finished.countDown()
            }
        }
        val handle = NativeSteamDownload.start(plan.toString(), listener)
        assertNotEquals("Native download must start", 0L, handle)
        try {
            assertTrue("Local manifest run timed out", finished.await(20, TimeUnit.SECONDS))
            return result.get()
        } finally {
            if (finished.count != 0L) NativeSteamDownload.cancel(handle)
            NativeSteamDownload.release(handle)
        }
    }

    private fun manifest(root: File, gid: ULong) = File(root, "input.manifest").also { file ->
        DepotManifest().apply {
            depotID = 100; manifestGID = gid.toLong()
            files = arrayListOf(FileData("empty.bin", ByteArray(20), mutableListOf(), EnumSet.noneOf(EDepotFileFlag::class.java), 0L, ByteArray(20), ""))
        }.saveToFile(file.path)
    }
    private fun archive(root: File, name: String) = File(root, "payload.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            out.putNextEntry(ZipEntry(name)); out.write("test payload".toByteArray()); out.closeEntry()
        }
    }
    private fun withDirectory(action: (File) -> Unit) {
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "ex-native-test").toFile()
        try { action(dir) } finally { dir.deleteRecursively() }
    }
}
