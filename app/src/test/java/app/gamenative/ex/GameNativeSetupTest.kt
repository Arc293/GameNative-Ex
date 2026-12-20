package app.gamenative.ex

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameNativeSetupTest {
    private val steam = "Program Files (x86)/Steam/"

    @Test fun recordsNativeSetupAcrossLegacyColdClientAndRealSteamBranches() {
        listOf(
            "bin/steam_api64.dll", "bin/steam_api64.dll.orig", "bin/steam_interfaces.txt",
            "steam_appid.txt", "orig_dll_path.txt", "game.exe", "game.exe.original.exe",
            "game.exe.unpacked.exe", "bin/steam_settings/configs.app.ini", ".steam_ceg_wrapped",
        ).forEach { path -> assertTrue(path, GameNativeSetup.selectedSetupPath("game", path, 71)) }
        listOf(
            "steamclient.dll", "steamclient_loader_x64.exe", "ColdClientLoader.ini", "steam.cfg",
            "steam_settings/configs.user.ini", "extra_dlls/loader.dll", "steamclient_backup/steamclient.dll.orig",
            "steamapps/appmanifest_71.acf", "steamapps/depotcache/123_456.manifest",
            "steamhost_controller_71.vdf", "steamhost_ceg", "steamhost_ceg_result",
        ).forEach { path -> assertTrue(path, GameNativeSetup.selectedSetupPath("steam", steam + path, 71)) }
        assertTrue(GameNativeSetup.selectedSetupPath("steam", "steamhost_ceg.bat", 71))
    }

    @Test fun excludesSavesAccountDataOtherGamesAndSharedRuntime() {
        listOf("saves/progress.dat", "userdata/account.json", "textures/level.pak")
            .forEach { path -> assertFalse(path, GameNativeSetup.selectedSetupPath("game", path, 71)) }
        listOf(
            "userdata/123/config/localconfig.vdf", "config/loginusers.vdf", "logs/connection_log.txt",
            "steamapps/appmanifest_72.acf", "steamhost_controller_72.vdf",
        ).forEach { path -> assertFalse(path, GameNativeSetup.selectedSetupPath("steam", steam + path, 71)) }
        listOf("users/steamuser/Documents/save.dat", "windows/system32/kernel32.dll", "other.exe")
            .forEach { path -> assertFalse(path, GameNativeSetup.selectedSetupPath("steam", path, 71)) }
        assertFalse(GameNativeSetup.selectedSetupPath("runtime", "steamclient.dll", 71))
    }

    @Test fun everyLegacySetupMarkerRequiresRecoveryInformation() {
        val directory = Files.createTempDirectory("legacy-setup").toFile()
        try {
            val roots = mapOf("game" to directory)
            assertFalse(GameNativeSetup.hasOldSetup(roots))
            listOf(".steam_dll_replaced", ".steam_dll_restored", ".steam_coldclient_used", ".steam_ceg_wrapped")
                .forEach { marker ->
                    val file = File(directory, marker)
                    file.writeText("")
                    assertTrue(marker, GameNativeSetup.hasOldSetup(roots))
                    assertTrue(file.delete())
                }
            File(directory, ".download_complete").writeText("")
            assertFalse(GameNativeSetup.hasOldSetup(roots))
            assertFalse(GameNativeSetup.hasOldSetup(emptyMap()))
        } finally { directory.deleteRecursively() }
    }
}
