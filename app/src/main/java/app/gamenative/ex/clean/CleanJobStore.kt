package app.gamenative.ex.clean

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Private noBackup storage; credentials here never enter settings exports. */
internal class CleanJobStore(private val directory: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val file = File(directory, "jobs.json")
    private var recoveryBlocked = false
    var recoveryMessage: String? = null
        private set

    @Synchronized
    fun read(): List<CleanDownloadJob> {
        if (!file.exists()) return emptyList()
        return try {
            require(file.length() in 1..16L * 1024 * 1024)
            json.decodeFromString<List<CleanDownloadJob>>(file.readText()).map(CleanPolicy::recover)
        } catch (_: Exception) {
            recoveryMessage =
                "Saved download history could not be read; the original private snapshot was retained"
            val backup = File(directory, "jobs-unreadable-${System.currentTimeMillis()}.json")
            if (!file.renameTo(backup)) {
                recoveryBlocked = true
                recoveryMessage =
                    "Saved download history could not be recovered; storage is unavailable. The original snapshot was retained"
            }
            emptyList()
        }
    }

    @Synchronized
    fun write(jobs: List<CleanDownloadJob>) {
        check(!recoveryBlocked) { "Saved download history storage is unavailable" }
        check(directory.mkdirs() || directory.isDirectory)
        val temporary = File(directory, "jobs.tmp")
        temporary.outputStream().use { stream ->
            stream.write(json.encodeToString(jobs).toByteArray())
            stream.fd.sync()
        }
        Files.move(
            temporary.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    }
}
