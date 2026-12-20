package app.gamenative.ex.tools

import android.content.Context
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException

/** Active Wine runtime supplies a staged-file executor and clears it when the runtime stops. */
object SteamlessRuntimeBridge {
    @Volatile var runtime: SteamlessRuntime? = null
}
class ToolsService(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "steamidra-tools").apply { mkdirs() }
    private val staging = File(appContext.cacheDir, "steamidra-tools").apply { mkdirs() }
    val stagingDirectory: File get() = staging
    val journal = app.gamenative.ex.ExIntegration.journal(appContext)
    val saves = SaveBackupService(File(root, "saves"), journal)
    val catalog = CrakFilesCatalog()
    val providers: List<FixProvider> = listOf(
        ImportedFixProvider("online-fix", "Online Fix", journal),
        ImportedFixProvider("crakfiles", "CrakFiles", journal),
        GoldbergProvider(journal) { appContext.assets.open("steampipe/$it").use { input -> input.readBytes() } },
        ColdClientProvider(journal) { coldClientPayload() },
        ColdLoaderProvider(journal),
        SteamlessProvider(journal, staging, SteamlessRuntime { input ->
            (SteamlessRuntimeBridge.runtime ?: error("Start the Wine runtime before using Steamless")).unpack(input)
        }, runtimeReady = { SteamlessRuntimeBridge.runtime != null }),
        DlcFixProvider("smokeapi", journal), DlcFixProvider("creamapi", journal),
        DlcFixProvider("uplay-r1", journal), DlcFixProvider("uplay-r2", journal),
    )
    fun importDirectory(directory: File): File {
        val files = SafePaths.files(directory)
        require(files.sumOf { it.length() } <= 256L * 1024 * 1024) { "Payload exceeds 256 MiB" }
        val destination = FilesHelper.temporaryDirectory(staging, "import")
        try {
            files.forEach { file ->
                val out = SafePaths.resolve(destination, file.relativeTo(directory).invariantSeparatorsPath)
                out.parentFile!!.mkdirs(); file.copyTo(out)
            }
            return destination
        } catch (e: Throwable) { destination.deleteRecursively(); throw e }
    }
    /** Passwords are archive passwords only, never persisted in settings or history. */
    fun importArchive(archive: File, password: String = "cs.rin.ru"): File {
        val destination = FilesHelper.temporaryDirectory(staging, "archive")
        var reader = 0L
        try {
            reader = Archive.readNew()
            Archive.readSupportFilterAll(reader); Archive.readSupportFormatAll(reader)
            listOf(password, "cs.rin.ru", "online-fix.me").filter { it.isNotEmpty() }.distinct().forEach {
                Archive.readAddPassphrase(reader, it.toByteArray())
            }
            Archive.readOpenFileName(reader, archive.absolutePath.toByteArray(), 64 * 1024L)
            var count = 0; var total = 0L
            val seen = mutableSetOf<String>(); val buffer = ByteBuffer.allocateDirect(64 * 1024)
            while (true) {
                check(!Thread.currentThread().isInterrupted) { "Import cancelled" }
                val entry = try { Archive.readNextHeader(reader) } catch (e: ArchiveException) { if (e.code == Archive.ERRNO_EOF) break else throw e }
                if (entry == 0L) break
                require(++count <= 20_000) { "Too many archive entries" }
                val name = (ArchiveEntry.pathnameUtf8(entry) ?: error("Archive entry has no name")).trimEnd('/')
                require(name.length <= 1024 && seen.add(name.lowercase())) { "Duplicate or oversized archive path" }
                val dest = SafePaths.resolve(destination, name)
                require(ArchiveEntry.hardlink(entry) == null && ArchiveEntry.symlink(entry) == null) { "Archive links are not allowed" }
                when (ArchiveEntry.filetype(entry)) {
                    ArchiveEntry.AE_IFDIR -> check(dest.mkdirs() || dest.isDirectory)
                    ArchiveEntry.AE_IFREG, 0 -> {
                        check(dest.parentFile!!.mkdirs() || dest.parentFile!!.isDirectory)
                        FileOutputStream(dest).use { output ->
                            while (true) {
                                check(!Thread.currentThread().isInterrupted) { "Import cancelled" }
                                buffer.clear()
                                try { Archive.readData(reader, buffer) } catch (e: ArchiveException) { if (e.code == Archive.ERRNO_EOF) break else throw e }
                                val read = buffer.position(); if (read == 0) break
                                total += read; require(total <= 256L * 1024 * 1024) { "Archive exceeds 256 MiB" }
                                buffer.flip(); while (buffer.hasRemaining()) output.channel.write(buffer)
                            }
                        }
                    }
                    else -> error("Unsupported archive entry: $name")
                }
            }
            require(SafePaths.files(destination).isNotEmpty()) { "Empty archive" }
            return destination
        } catch (e: Throwable) { destination.deleteRecursively(); throw e }
        finally { if (reader != 0L) { runCatching { Archive.readClose(reader) }; runCatching { Archive.readFree(reader) } } }
    }
    private fun coldClientPayload(): File {
        val imageFs = ImageFs.find(appContext)
        val archive = File(imageFs.getFilesDir(), "experimental-drm-20260116.tzst")
        require(archive.isFile) { "Download the GameNative runtime components first, or import a gbe_fork ColdClient payload" }
        val destination = FilesHelper.temporaryDirectory(staging, "coldclient")
        // The bundled, pinned runtime archive is the same payload used by SteamUtils.replaceSteamclientDll.
        try {
            check(TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, archive, destination)) { "Cannot extract ColdClient runtime" }
            return destination
        } catch (error: Throwable) {
            destination.deleteRecursively()
            throw error
        }
    }
}
