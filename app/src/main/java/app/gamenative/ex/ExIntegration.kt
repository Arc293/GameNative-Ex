package app.gamenative.ex

import android.content.Context
import app.gamenative.PrefManager
import app.gamenative.data.*
import app.gamenative.db.dao.SteamAppDao
import app.gamenative.enums.*
import app.gamenative.service.SteamService
import app.gamenative.service.download.SteamDownloadMode
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.ex.hubcap.ManifestBundle
import app.gamenative.ex.tools.FixJournal
import app.gamenative.utils.generateSteamApp
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.types.DepotManifest
import java.io.File
import java.util.EnumSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ExDatabaseEntryPoint { fun steamAppDao(): SteamAppDao }

/** Connects provider data to GameNative without manufacturing Steam account licenses. */
object ExIntegration {
    private var appContext: Context? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val manifestSizes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pinnedBundles = java.util.concurrent.ConcurrentHashMap<Int, ManifestBundle>()
    val sourceChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)
    fun initialize(context: Context) { appContext = context.applicationContext }
    private fun dao(context: Context) = EntryPointAccessors.fromApplication(context.applicationContext, ExDatabaseEntryPoint::class.java).steamAppDao()
    private fun prefs(context: Context) = context.getSharedPreferences("steamidra-integration", Context.MODE_PRIVATE)
    fun usesHubcap(context: Context, appId: Int) = prefs(context).getBoolean("hubcap_$appId", true)
    fun useHubcap(context: Context, appId: Int, enabled: Boolean) {
        check(SteamService.getDownloadingAppInfoOf(appId) == null) { "Finish or remove the queued download before changing its source" }
        clearPin(appId)
        check(prefs(context).edit().putBoolean("hubcap_$appId", enabled).commit())
        sourceChanges.value += 1
    }
    fun registrationRemoved(appId: Int) {
        if (SteamService.getDownloadingAppInfoOf(appId) == null) clearPin(appId)
        sourceChanges.value += 1
    }

    fun bundle(appId: Int): ManifestBundle? {
        val context = appContext ?: return null
        pinnedBundles[appId]?.let { return it }
        val pin = pinFile(context, appId)
        val repository = HubcapRepository.get(context)
        if (!pin.isFile) {
            if (!usesHubcap(context, appId) || repository.isKnownAbsent(appId)) return null
            repository.peekBundle(appId)?.let { return it }
        }
        return runBlocking(Dispatchers.IO) {
            if (pin.isFile) readPinnedBundle(pin).also { pinnedBundles[appId] = it }
            else if (usesHubcap(context, appId)) repository.getBundle(appId) else null
        }
    }
    private fun readPinnedBundle(file: File): ManifestBundle = try {
        json.decodeFromString<ManifestBundle>(file.readText())
    } catch (_: Exception) {
        // Serialization errors may quote key material from their input.
        error("Saved manifest selection is damaged; remove the interrupted download and fetch manifests again")
    }

    suspend fun register(context: Context, bundle: ManifestBundle) = withContext(Dispatchers.IO) {
        if (SteamService.getDownloadingAppInfoOf(bundle.appId) == null) clearPin(bundle.appId)
        val appDao = dao(context)
        val previous = appDao.findApp(bundle.appId)
        val steamApps = SteamService.instance?.steamClient?.getHandler(SteamApps::class.java)
        val metadata = if (previous?.receivedPICS == true) previous else withTimeoutOrNull(15_000) {
            try {
                steamApps?.picsGetProductInfo(apps = listOf(PICSRequest(bundle.appId)), packages = emptyList())?.await()
                    ?.results?.flatMap { it.apps.values }?.firstOrNull()?.keyValues?.generateSteamApp()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        // Keep owned metadata intact. Provider depots are overlaid when that source is selected.
        if (previous == null || !previous.receivedPICS) {
            appDao.insert(metadata ?: asSteamApp(bundle, previous))
        }
    }

    suspend fun download(context: Context, appId: Int) = withContext(Dispatchers.IO) {
        check(SteamService.isLoggedIn) { "Sign in to Steam before downloading" }
        val bundle = HubcapRepository.get(context).getBundle(appId) ?: error("Fetch this game's manifests first")
        register(context, bundle)
        check(SteamService.downloadApp(appId, SteamDownloadMode.INSTALL) != null) { "Download could not start. Check Wi-Fi and available depots." }
    }

    suspend fun refresh(context: Context, appId: Int) = withContext(Dispatchers.IO) {
        check(SteamService.getDownloadingAppInfoOf(appId) == null) { "Finish or remove the queued download before refreshing its manifests" }
        clearPin(appId)
        val current = HubcapRepository.get(context).getBundle(appId) ?: error("Game is not registered")
        register(context, HubcapRepository.get(context).import(appId, current.name))
    }

    fun gameDirectory(context: Context, appId: Int): File? = SteamService.getAppDirPath(appId)
        .takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }

    fun decorate(appId: Int, base: SteamApp?): SteamApp? = try {
        bundle(appId)?.let { asSteamApp(it, base) } ?: base
    } catch (error: Exception) {
        timber.log.Timber.w(error, "Could not load registered metadata for %d", appId)
        base
    }

    fun asSteamApp(bundle: ManifestBundle, base: SteamApp?): SteamApp {
        val depots = bundle.depots.mapNotNull { depot ->
            val original = base?.depots?.get(depot.depotId)
            if (original != null && !original.isWindowsCompatible) return@mapNotNull null
            val size = manifestSizes.getOrPut(depot.manifestPath) {
                val manifest = DepotManifest.loadFromFile(depot.manifestPath)
                    ?: error("Manifest is missing for depot ${depot.depotId}; fetch it again")
                manifest.files.orEmpty().sumOf { it.totalSize }
            }
            val info = ManifestInfo("public", depot.manifestId.toULong().toLong(), size, size)
            depot.depotId to (original?.copy(manifests = mapOf("public" to info), encryptedManifests = emptyMap()) ?: DepotInfo(
                depotId = depot.depotId, dlcAppId = depot.dlcAppId ?: SteamService.INVALID_APP_ID,
                depotFromApp = SteamService.INVALID_APP_ID, sharedInstall = false,
                osList = EnumSet.of(OS.windows), osArch = OSArch.Unknown,
                manifests = mapOf("public" to info), encryptedManifests = emptyMap(),
            ))
        }.toMap()
        val original = base ?: SteamApp(id = bundle.appId)
        val installDir = original.config.installDir.ifBlank { "SteaMidra_${bundle.appId}" }
        return original.copy(
            name = original.name.ifBlank { bundle.name }, type = AppType.game,
            releaseState = ReleaseState.released, osList = EnumSet.of(OS.windows),
            depots = (if (original.receivedPICS) original.depots.filterValues {
                !it.sharedInstall && it.dlcAppId == SteamService.INVALID_APP_ID
            } else emptyMap()) + depots,
            config = original.config.copy(installDir = installDir),
        )
    }

    /** Persist an immutable provider selection separately from Steam's changing catalog. */
    fun pin(appId: Int, forVerification: Boolean = false): ManifestBundle? {
        val context = appContext ?: return null
        val file = pinFile(context, appId)
        val installed = installedBundleFile(context, appId)
        val selected = if (!file.isFile && forVerification && usesHubcap(context, appId) && installed.isFile)
            readPinnedBundle(installed) else bundle(appId) ?: return null
        if (!file.exists()) {
            file.parentFile!!.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { out -> out.write(json.encodeToString(selected).toByteArray()); out.fd.sync() }
            check(tmp.renameTo(file)) { "Could not persist selected manifests" }
        }
        pinnedBundles[appId] = selected
        return selected
    }
    fun completePin(appId: Int) {
        appContext?.let { context ->
            val pin = pinFile(context, appId)
            if (pin.isFile) {
                val installed = installedBundleFile(context, appId)
                installed.parentFile!!.mkdirs()
                val temp = File(installed.path + ".tmp")
                temp.outputStream().use { out -> out.write(pin.readBytes()); out.fd.sync() }
                check(temp.renameTo(installed)) { "Could not record installed manifest selection" }
            } else installedBundleFile(context, appId).delete()
        }
        clearPin(appId)
    }
    fun clearPin(appId: Int) {
        pinnedBundles.remove(appId)
        appContext?.let { pinFile(it, appId).delete() }
    }
    private fun pinFile(context: Context, appId: Int) = File(context.noBackupFilesDir, "steamidra-downloads/$appId.json")
    private fun installedBundleFile(context: Context, appId: Int) = File(context.noBackupFilesDir, "steamidra-installed/$appId.json")
    fun hasProviderInstallation(appId: Int): Boolean = appContext?.let { installedBundleFile(it, appId).isFile } == true
    fun forgetInstallation(appId: Int) {
        clearPin(appId)
        appContext?.let { installedBundleFile(it, appId).delete(); cancelQueuedSteamless(it, appId) }
    }

    fun hasExplicitFixes(context: Context, appId: Int): Boolean = journal(context).history(appId.toString())
        .any { it.providerId != "save-restore" && it.state in setOf("APPLIED", "STALE", "PREPARED", "RECOVERY_REQUIRED", "ROLLING_BACK") }
    fun journal(context: Context) = FixJournal(File(context.filesDir, "steamidra-tools/journal"), beforeApply = { target, provider ->
        val id = target.gameId.toInt()
        check(provider == "steamless" || !app.gamenative.ex.tools.GameRuntimeLeases.isPreparing(id)) { "Game is launching; close it before changing game files" }
        if (provider != "save-restore") {
            GameNativeSetup.controller(context).requireManual(id)
        }
    }, beforeRollback = { target ->
        check(!app.gamenative.ex.tools.GameRuntimeLeases.isPreparing(target.gameId.toInt())) { "Game is launching; close it before restoring files" }
    })

    fun hasQueuedSteamless(context: Context, appId: Int) = prefs(context).contains("steamless_$appId")
    fun cancelQueuedSteamless(context: Context, appId: Int) {
        check(prefs(context).edit().remove("steamless_$appId").commit())
    }
    fun queueSteamless(context: Context, appId: Int, executable: String) = app.gamenative.ex.tools.GameLocks.withLock(appId.toString()) {
        GameNativeSetup.controller(context).requireManual(appId)
        check(!app.gamenative.ex.tools.GameRuntimeLeases.isPreparing(appId)) { "Close the game before queuing Steamless" }
        val root = gameDirectory(context, appId) ?: error("Install the game first")
        val file = app.gamenative.ex.tools.SafePaths.resolve(root, executable)
        require(file.isFile && file.extension.equals("exe", true)) { "Choose an installed executable" }
        check(prefs(context).edit().putString("steamless_$appId", executable).commit())
    }

    /** Called before the Wine launcher starts the game, never against a running executable. */
    fun runQueuedSteamless(context: Context, appId: Int, runtime: app.gamenative.ex.tools.SteamlessRuntime) {
        val executable = prefs(context).getString("steamless_$appId", null) ?: return
        val root = gameDirectory(context, appId) ?: error("Game directory is missing")
        val original = app.gamenative.ex.tools.SafePaths.resolve(root, executable)
        val alreadyApplied = journal(context).history(appId.toString()).any { operation ->
            operation.providerId == "steamless" && operation.state == "APPLIED" && operation.rootPath == root.canonicalPath &&
                operation.entries.any { entry -> entry.path == executable && original.isFile && entry.appliedHash == FixJournal.hash(original.readBytes()) }
        }
        if (alreadyApplied) {
            cancelQueuedSteamless(context, appId)
            return
        }
        val provider = app.gamenative.ex.tools.SteamlessProvider(
            journal(context), File(context.cacheDir, "steamidra-tools"), runtime,
        )
        provider.apply(app.gamenative.ex.tools.FixRequest(
            app.gamenative.ex.tools.FixTarget(appId.toString(), root), options = mapOf("executable" to executable),
        ))
        cancelQueuedSteamless(context, appId)
    }
}
