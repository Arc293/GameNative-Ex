package com.winlator.xenvironment.components

import android.app.Application
import com.winlator.core.envvars.EnvVars
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class GamepadEnvironmentTest {
    @Test fun nativeReaderUsesTheAndroidWritersFilesDirectoryForEveryPlayer() {
        val context = RuntimeEnvironment.getApplication()
        val launch = EnvVars()
        BionicProgramLauncherComponent.configureGamepadEnvironment(context, launch, null)
        assertEquals(context.filesDir.absolutePath, launch.get("EVSHIM_BASE_PATH"))
        for (player in 0..3) {
            val name = if (player == 0) "gamepad.mem" else "gamepad$player.mem"
            val nativeReader = File(launch.get("EVSHIM_BASE_PATH"), "gamepad_shm/$name")
            val androidWriter = File(context.filesDir, "gamepad_shm/$name")
            assertEquals(androidWriter.canonicalFile, nativeReader.canonicalFile)
        }
    }

    @Test fun staleContainerPathCannotRedirectControllerInputToOriginalApp() {
        val context = RuntimeEnvironment.getApplication()
        val launch = EnvVars("EVSHIM_MAX_PLAYERS=4")
        val extra = EnvVars("EVSHIM_BASE_PATH=/data/data/app.gamenative/files DXVK_HUD=fps")
        BionicProgramLauncherComponent.configureGamepadEnvironment(context, launch, extra)
        assertEquals(context.filesDir.absolutePath, launch.get("EVSHIM_BASE_PATH"))
        assertEquals("fps", launch.get("DXVK_HUD"))
        assertEquals("4", launch.get("EVSHIM_MAX_PLAYERS"))
    }
}
