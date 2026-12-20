package app.gamenative.ex

import android.content.Context
import app.gamenative.service.SteamService
import app.gamenative.ex.tools.*
import com.winlator.container.ContainerManager
import java.io.File

/** One per-game choice, independent of the manifest/download source. */
object GameNativeSetup {
    private fun preferences(context: Context) = context.getSharedPreferences("steamidra-game-setup", Context.MODE_PRIVATE)
    private fun backup(context: Context, appId: Int) = AutomaticSetupBackup(File(context.noBackupFilesDir, "automatic-setup/$appId"))
    private fun manualWork(context: Context, appId: Int) =
        ExIntegration.hasExplicitFixes(context, appId) || ExIntegration.hasQueuedSteamless(context, appId)

    fun controller(context: Context): GameSetupModeController {
        val prefs = preferences(context)
        return GameSetupModeController(
            read = { id -> if (prefs.contains("automatic_$id")) prefs.getBoolean("automatic_$id", true) else null },
            write = { id, value -> check(prefs.edit().putBoolean("automatic_$id", value).commit()) { "Could not save setup mode" } },
            hasManualWork = { manualWork(context, it) },
            restoreAutomatic = { restore(context, it) },
            prepareAutomatic = { id ->
                ContainerManager(context).getContainerById("STEAM_$id")?.let { container ->
                    container.setNeedsUnpacking(true)
                    container.saveData()
                }
            },
            isPreparing = GameRuntimeLeases::isPreparing,
        )
    }
    fun isAutomatic(context: Context, appId: Int) = controller(context).isAutomatic(appId)

    /** The caller holds the game mutation lease, or the runtime's retained lease. */
    fun begin(context: Context, appId: Int): AutomaticSetupBackup.Capture? {
        check(isAutomatic(context, appId)) { "Automatic setup is disabled for this game" }
        val roots = roots(context, appId, createSteamRoot = true)
        if (roots.isEmpty()) return null
        val backup = backup(context, appId)
        // Old upstream markers cannot prove which config files predated setup. Do not
        // label already-modified files as a pristine baseline.
        check(backup.hasSnapshot() || !hasOldSetup(roots)) {
            "This game has GameNative changes from before restore tracking. Restore or verify its clean game files before enabling tracked automatic setup."
        }
        return backup.begin(roots, selected = { root, path -> selectedSetupPath(root, path, appId) },
            descend = { root, path ->
                root == "game" || path in setOf("Program Files (x86)", "Program Files (x86)/Steam") ||
                    path.removePrefix("Program Files (x86)/Steam/").let { relative ->
                        relative in setOf("steamapps", "steamapps/common", "steamapps/depotcache") ||
                            relative.substringBefore('/') in setOf("steam_settings", "extra_dlls", "steamclient_backup")
                    }
            },
            selectedLink = { root, path -> root == "steam" &&
                path == "Program Files (x86)/Steam/steamapps/common/${roots.getValue("game").name}" })
    }

    private fun restore(context: Context, appId: Int) {
        val roots = roots(context, appId, createSteamRoot = false)
        val backup = backup(context, appId)
        if (backup.hasSnapshot()) backup.restore(roots)
        else check(!hasOldSetup(roots)) {
            "No restore record exists for this older GameNative setup. Restore or verify the game's clean files first; manual mode was not enabled."
        }
    }

    private fun roots(context: Context, appId: Int, createSteamRoot: Boolean): Map<String, File> {
        val app = SteamService.getAppInfoOf(appId)
        val installed = SteamService.getInstalledApp(appId)
        if (SteamService.getAppDirName(app).isBlank() && installed?.customInstallPath.isNullOrBlank()) return emptyMap()
        val game = File(SteamService.getAppDirPath(appId)).takeIf { it.isDirectory }?.canonicalFile ?: return emptyMap()
        val result = linkedMapOf("game" to game)
        ContainerManager(context).getContainerById("STEAM_$appId")?.rootDir?.let { containerRoot ->
            val steam = File(containerRoot, ".wine/drive_c/Program Files (x86)/Steam")
            if (createSteamRoot) check(steam.mkdirs() || steam.isDirectory) { "Cannot prepare the game's Steam directory" }
            if (steam.isDirectory) result["steam"] = File(containerRoot, ".wine/drive_c").canonicalFile
        }
        return result
    }

    internal fun hasOldSetup(roots: Map<String, File>): Boolean = roots["game"]?.let { root ->
        listOf(".steam_dll_replaced", ".steam_dll_restored", ".steam_coldclient_used", ".steam_ceg_wrapped").any { File(root, it).exists() }
    } == true

    internal fun selectedSetupPath(root: String, path: String, appId: Int): Boolean {
        val parts = path.lowercase().split('/')
        val name = parts.last()
        if (root == "game") return "steam_settings" in parts || name.endsWith(".exe") ||
            name in setOf("steam_api.dll", "steam_api64.dll", "steam_api.dll.orig", "steam_api64.dll.orig", "steam_interfaces.txt", "steam_appid.txt", "orig_dll_path.txt") ||
            (parts.size == 1 && name in setOf(".steam_dll_replaced", ".steam_dll_restored", ".steam_coldclient_used", ".steam_ceg_wrapped"))
        if (root == "steam") {
            if (path == "steamhost_ceg.bat") return true
            val prefix = "Program Files (x86)/Steam/"
            if (!path.startsWith(prefix)) return false
            return selectedSteamPath(path.removePrefix(prefix), appId)
        }
        return false
    }

    private fun selectedSteamPath(path: String, appId: Int): Boolean {
        val parts = path.lowercase().split('/')
        val name = parts.last()
        return parts.first() in setOf("steam_settings", "extra_dlls", "steamclient_backup") ||
            path.equals("steamapps/appmanifest_$appId.acf", true) ||
            path.startsWith("steamapps/depotcache/", true) ||
            path.equals("steamhost_controller_$appId.vdf", true) ||
            path in setOf("steamhost_ceg", "steamhost_ceg_result") ||
            (parts.size == 1 && (name.endsWith(".dll") || name.endsWith(".exe") || name.endsWith(".ini") || name == "steam.cfg" || name == "steam_appid.txt" || name == "steam_interfaces.txt"))
    }
}
