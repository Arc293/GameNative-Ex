package app.gamenative.ex.hubcap

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Private immutable manifest selections. Loading a selection never registers a library game. */
internal class HubcapBundleCache(
    private val directory: File,
    private val validate: (ManifestBundle) -> Unit,
) {
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getOrFetch(
        appId: Int,
        refresh: Boolean,
        fallback: suspend () -> ManifestBundle?,
        fetch: suspend () -> ManifestBundle,
    ): ManifestBundle = lock.withLock {
        require(appId > 0)
        val selection = File(directory, "$appId.json")
        if (!refresh && selection.isFile) {
            return@withLock try {
                check(selection.length() in 1..4L * 1024 * 1024)
                val bundle = json.decodeFromString<ManifestBundle>(selection.readText())
                check(bundle.appId == appId)
                validate(bundle)
                bundle
            } catch (_: Exception) {
                // Decoder errors can quote the input, including depot keys. Never expose them.
                throw HubcapException("Cached manifests are missing or invalid. Use Refresh manifests to fetch a new selection.")
            }
        }
        val bundle = (if (!refresh) fallback() else null) ?: fetch()
        check(bundle.appId == appId) { "Manifest selection belongs to another game" }
        validate(bundle)
        currentCoroutineContext().ensureActive()
        check(directory.mkdirs() || directory.isDirectory) { "Cannot create private manifest cache" }
        val temporary = File.createTempFile("$appId-", ".tmp", directory)
        try {
            temporary.outputStream().use {
                it.write(json.encodeToString(bundle).toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            currentCoroutineContext().ensureActive()
            Files.move(temporary.toPath(), selection.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
        bundle
    }
}
