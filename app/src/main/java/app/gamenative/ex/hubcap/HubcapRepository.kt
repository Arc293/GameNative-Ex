package app.gamenative.ex.hubcap

import android.content.Context
import androidx.room.Room
import `in`.dragonbra.javasteam.types.DepotManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Owns Hubcap registrations; never writes or fabricates Steam licenses. */
class HubcapRepository private constructor(context: Context) {
    private val root = File(context.noBackupFilesDir, "hubcap").apply { check(mkdirs() || isDirectory) }
    private val bundles = File(root, "bundles").apply { check(mkdirs() || isDirectory) }
    private val database = Room.databaseBuilder(context.applicationContext, HubcapDatabase::class.java, File(root, "registrations.db").absolutePath).build()
    private val dao = database.registrations()
    private val keyStore = HubcapKeyStore(File(root, "api-key.enc"))
    private val client = HubcapClient()
    private val changes = Mutex()
    private val validatedBundles = ConcurrentHashMap<Int, ManifestBundle>()
    private val absentApps = ConcurrentHashMap.newKeySet<Int>()
    private val bundleCache = HubcapBundleCache(File(root, "manual-cache"), ::validateBundle)

    val registrations: Flow<List<HubcapRegistration>> = dao.observe().map { rows ->
        rows.map { HubcapRegistration(it.app.appId, it.app.name, it.app.registeredAt, it.depots.size, it.app.buildId) }
    }.distinctUntilChanged()

    suspend fun getApiKey(): String? = withContext(Dispatchers.IO) { keyStore.read() }
    suspend fun saveApiKey(key: String): Unit = withContext(Dispatchers.IO) { keyStore.save(key) }
    suspend fun validateApiKey(key: String): HubcapUserStats = client.stats(key.trim())
    suspend fun stats(): HubcapUserStats = client.stats(requireKey())
    suspend fun status(appId: Int): HubcapGameStatus = client.status(requireKey(), appId)
    suspend fun search(query: String, limit: Int = 50): List<HubcapGame> = client.search(requireKey(), query.trim(), limit)
    suspend fun getLibrary(limit: Int = 50, offset: Int = 0, search: String? = null): HubcapLibraryPage = client.library(requireKey(), limit, offset, search)

    suspend fun `import`(appId: Int, name: String): ManifestBundle = importGame(appId, name)

    suspend fun importGame(appId: Int, name: String): ManifestBundle = withContext(Dispatchers.IO) {
        val bundle = fetchBundle(appId, name, refresh = true)
        changes.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                dao.replace(RegisteredApp(appId, bundle.name, bundle.registeredAt, bundle.buildId), bundle.depots.map {
                    RegisteredDepot(appId, it.depotId, it.manifestId, it.depotKeyHex, it.manifestPath, it.dlcAppId)
                })
                absentApps.remove(appId)
                validatedBundles[appId] = bundle
            }
        }
        bundle
    }

    /** Explicit discovery fetch, independent of library registration and its source preferences. */
    suspend fun fetchBundle(appId: Int, name: String, refresh: Boolean = false): ManifestBundle = withContext(Dispatchers.IO) {
        if (appId <= 0 || name.isBlank() || name.length > 500) throw HubcapException("Invalid game selection")
        bundleCache.getOrFetch(appId, refresh, { getBundle(appId) }) { fetchFreshBundle(appId, name) }
    }

    private suspend fun fetchFreshBundle(appId: Int, name: String): ManifestBundle {
        if (appId <= 0 || name.isBlank() || name.length > 500) throw HubcapException("Invalid game registration")
        val key = requireKey()
        val quota = client.stats(key)
        if (quota.canMakeRequests == false) throw HubcapException("Hubcap daily request limit reached (${quota.dailyUsage ?: "?"}/${quota.dailyLimit ?: "?"})")
        val archive = HubcapArchive.read(client.manifest(key, appId))
        val luaFiles = archive.filterKeys { it.substringAfterLast('/').endsWith(".lua", ignoreCase = true) }
        if (luaFiles.size != 1) throw HubcapException("Hubcap bundle must contain exactly one Lua metadata file")
        val lua = try { luaFiles.values.single().decodeToString(throwOnInvalidSequence = true) }
        catch (e: Exception) { throw HubcapException("Hubcap Lua metadata is not valid UTF-8", e) }
        val parsed = HubcapLuaParser.parse(lua, appId)
        val manifestFiles = archive.filterKeys { it.endsWith(".manifest", ignoreCase = true) }.entries.groupBy { it.key.substringAfterLast('/') }
        return changes.withLock {
            val directory = File(bundles, "$appId-${UUID.randomUUID()}")
            if (!directory.mkdirs()) throw HubcapException("Could not create private manifest storage")
            var committed = false
            try {
                val depots = parsed.depots.map { depot ->
                    currentCoroutineContext().ensureActive()
                    val filename = "${depot.depotId}_${depot.manifestId}.manifest"
                    val entries = manifestFiles[filename] ?: throw HubcapException("Missing manifest for depot ${depot.depotId}")
                    if (entries.size != 1) throw HubcapException("Duplicate manifest for depot ${depot.depotId}")
                    val bytes = entries.single().value
                    validateManifest(bytes, depot)
                    val file = File(directory, filename)
                    file.outputStream().use { it.write(bytes); it.fd.sync() }
                    HubcapDepot(depot.depotId, depot.manifestId, depot.depotKeyHex, file.absolutePath, depot.dlcAppId)
                }
                val bundle = ManifestBundle(appId, name.trim(), depots, parsed.buildId)
                currentCoroutineContext().ensureActive()
                // Validated versions are immutable. Cached selections and paused jobs may retain them.
                committed = true
                bundle
            } finally {
                // Completed versions are immutable and retained: paused native downloads may refer to them.
                if (!committed) directory.deleteRecursively()
            }
        }
    }

    /** Unregister only; active/paused downloads may still hold a persisted version pin. */
    suspend fun remove(appId: Int): Unit = changes.withLock {
        withContext(NonCancellable) {
            dao.remove(appId)
            validatedBundles.remove(appId)
            absentApps.add(appId)
            Unit
        }
    }

    /** Already-validated immutable bundle, with no disk or database access. Null until first load. */
    fun peekBundle(appId: Int): ManifestBundle? = validatedBundles[appId]

    /** A prior lookup proved this app has no registration; official-library rendering can skip IO. */
    fun isKnownAbsent(appId: Int): Boolean = appId in absentApps

    suspend fun getBundle(appId: Int): ManifestBundle? = withContext(Dispatchers.IO) {
        changes.withLock {
            validatedBundles[appId]?.let { return@withLock it }
            if (appId in absentApps) return@withLock null
            val row = dao.get(appId) ?: run {
                absentApps.add(appId)
                return@withLock null
            }
            val depots = row.depots.map {
                val depot = HubcapDepot(it.depotId, it.manifestId, it.depotKeyHex, it.manifestPath, it.dlcAppId)
                validateStoredDepot(depot)
                depot
            }
            if (depots.isEmpty()) throw HubcapException("Registered game has no depot manifests")
            ManifestBundle(row.app.appId, row.app.name, depots, row.app.buildId, row.app.registeredAt).also {
                validatedBundles[appId] = it
            }
        }
    }

    private suspend fun requireKey(): String = getApiKey()?.takeIf { it.isNotBlank() } ?: throw HubcapException("Add your Hubcap API key in Settings")

    private fun validateBundle(bundle: ManifestBundle) {
        if (bundle.appId <= 0 || bundle.depots.isEmpty() || bundle.depots.map { it.depotId }.distinct().size != bundle.depots.size) {
            throw HubcapException("Invalid cached manifest selection")
        }
        bundle.depots.forEach(::validateStoredDepot)
    }

    private fun validateStoredDepot(depot: HubcapDepot) {
        val file = File(depot.manifestPath)
        if (!file.canonicalPath.startsWith(bundles.canonicalPath + File.separator) || !file.isFile || file.length() !in 1..32L * 1024 * 1024) {
            throw HubcapException("Stored manifest is missing or invalid. Fetch manifests again.")
        }
        validateManifest(file.readBytes(), depot)
    }

    private fun validateManifest(bytes: ByteArray, depot: HubcapDepot) {
        HubcapManifestFrame.validate(bytes)
        try {
            val manifest = DepotManifest.deserialize(bytes)
            if (manifest.depotID != depot.depotId || manifest.manifestGID.toULong().toString() != depot.manifestId) {
                throw HubcapException("Depot manifest identity does not match its metadata")
            }
            val key = depot.depotKeyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            if (!manifest.decryptFilenames(key)) throw HubcapException("Depot key does not decrypt manifest filenames")
            manifest.files.forEach { file ->
                HubcapDepotPath.validate(file.fileName)
                file.linkTarget?.takeIf { it.isNotBlank() }?.let { HubcapDepotPath.validateLink(file.fileName, it) }
            }
            // Preserve the original validated manifest bytes on disk; downloader owns its decrypted working copy.
        } catch (e: HubcapException) { throw e }
        catch (e: Exception) { throw HubcapException("Invalid depot manifest or depot key for ${depot.depotId}", e) }
    }

    companion object {
        @Volatile private var instance: HubcapRepository? = null
        fun get(context: Context): HubcapRepository = instance ?: synchronized(this) {
            instance ?: HubcapRepository(context.applicationContext).also { instance = it }
        }
    }
}
