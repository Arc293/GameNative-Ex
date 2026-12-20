package app.gamenative.ex.ui

import android.content.Context
import app.gamenative.service.SteamService
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.ex.tools.SafePaths
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class ToolGameChoice(val appId: Int, val name: String)
internal data class DlcStatus(val manifestLines: List<String>, val availableIds: List<Int>, val installedIds: List<Int>, val installedDepots: List<Int>)
internal data class ToolGameContext(
    val appId: Int,
    val name: String,
    val root: File?,
    val wineUserRoot: File?,
    val executable: ToolExecutableSelection,
    val dlc: DlcStatus,
    val warning: String? = null,
    val launchOptions: Map<String, ToolLaunchOptions> = emptyMap(),
    val injectExtraDlls: Boolean = false,
)

/** Reads existing game/container metadata without creating containers or changing launch settings. */
internal class ToolGameContextLoader(private val context: Context) {
    suspend fun games(): List<ToolGameChoice> = withContext(Dispatchers.IO) {
        val registered = HubcapRepository.get(context).registrations.first().map { ToolGameChoice(it.appId, it.name) }
        val installed = SteamService.getAllInstalledApps().orEmpty().filter { it.isDownloaded || it.isImported }
        val names = SteamService.findSteamAppWithAppIds(installed.map { it.id }).orEmpty().associateBy { it.id }
        (registered + installed.map { ToolGameChoice(it.id, names[it.id]?.name ?: "Steam ${it.id}") })
            .distinctBy { it.appId }.sortedBy { it.name.lowercase() }
    }

    suspend fun load(appId: Int): ToolGameContext = withContext(Dispatchers.IO) {
        require(appId > 0) { "Select a game first" }
        val repository = HubcapRepository.get(context)
        var warning: String? = null
        val bundle = try { repository.getBundle(appId) } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            warning = "The saved manifest could not be read. Import it again to restore manifest details."
            null
        }
        val registered = repository.registrations.first().firstOrNull { it.appId == appId }
        val app = SteamService.getAppInfoOf(appId)
        val installed = SteamService.getInstalledApp(appId)
        require(app != null || registered != null || installed != null) { "This game is no longer in your library" }
        val root = ToolGameRoot.resolve(SteamService.getAppDirName(app), installed?.customInstallPath.orEmpty()) {
            SteamService.getAppDirPath(appId)
        }
        val container = ContainerManager(context).getContainerById("STEAM_$appId")
        val drives = mutableMapOf<String, String>()
        container?.let {
            Container.drivesIterator(it.drives).forEach { drive -> drives[drive[0]] = drive[1] }
            it.rootDir?.let { dir -> drives["C"] = File(dir, ".wine/drive_c").path }
        }
        val wine = container?.rootDir?.let { dir ->
            runCatching { SafePaths.resolve(dir, ".wine/drive_c/users").takeIf { it.isDirectory } }.getOrNull()
        }
        val scanned = mutableListOf<String>()
        if (root != null) {
            // Bound the inspection; never follow links outside the selected installation.
            for (file in root.walkTopDown().maxDepth(8).onEnter { !Files.isSymbolicLink(it.toPath()) }.take(10_000)) {
                currentCoroutineContext().ensureActive()
                if (file.isFile && !Files.isSymbolicLink(file.toPath()) && file.extension.equals("exe", true)) {
                    scanned += file.relativeTo(root).invariantSeparatorsPath
                }
            }
        }
        val available = (bundle?.depots.orEmpty().mapNotNull { it.dlcAppId } + app?.depots.orEmpty().values.map { it.dlcAppId })
            .filter { it > 0 }.distinct().sorted()
        val executable = ToolExecutableResolver.resolve(root, container?.executablePath.orEmpty(), app?.config?.launch.orEmpty().map { it.executable }, scanned, drives)
        val configured = ToolExecutableResolver.resolve(root, container?.executablePath.orEmpty(), emptyList(), emptyList(), drives).selected
        val catalogOptions = app?.config?.launch.orEmpty().mapNotNull { launch ->
            val relative = ToolExecutableResolver.resolve(root, launch.executable, emptyList(), emptyList(), drives).selected
            relative.takeIf { it.isNotBlank() }?.let { it to ToolLaunchOptions(launch.arguments, launch.workingDir) }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.first() }
        ToolGameContext(
            appId, app?.name?.takeIf { it.isNotBlank() } ?: registered?.name ?: "Steam $appId", root, wine,
            executable,
            DlcStatus(
                bundle?.depots.orEmpty().map { "Depot ${it.depotId} · manifest ${it.manifestId}" + (it.dlcAppId?.let { id -> " · DLC $id" } ?: "") },
                available, installed?.dlcDepots.orEmpty().filter { it > 0 }.distinct().sorted(), installed?.downloadedDepots.orEmpty(),
            ),
            warning,
            executable.choices.associateWith { ToolLaunchOptionsResolver.resolve(it, configured, container?.execArgs.orEmpty(), catalogOptions) },
            container?.isUnpackFiles == true,
        )
    }
}
