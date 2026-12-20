package app.gamenative.ex.tools

import org.junit.Assert.*
import org.junit.Test

class GameSetupModeControllerTest {
    private val choices = mutableMapOf<Int, Boolean>()
    private val manual = mutableSetOf<Int>()
    private val events = mutableListOf<String>()
    private fun controller(restore: (Int) -> Unit = { events += "restore:$it" }) = GameSetupModeController(
        { choices[it] }, { id, enabled -> events += "save:$id:$enabled"; choices[id] = enabled },
        { it in manual }, restore, { events += "prepare:$it" },
    )
    @Test fun newGamesDefaultToAutomaticWhileExistingManualWorkIsProtected() {
        val mode = controller()
        assertTrue(mode.isAutomatic(71))
        manual += 72
        assertFalse(mode.isAutomatic(72))
        manual -= 72
        assertFalse(mode.isAutomatic(72))
        assertTrue(mode.isAutomatic(71))
    }
    @Test fun disablingRestoresBeforePersistingAndOnlyChangesSelectedGame() {
        val mode = controller()
        mode.setAutomatic(71, false)
        assertEquals(listOf("restore:71", "save:71:false"), events)
        assertFalse(controller().isAutomatic(71))
        assertTrue(controller().isAutomatic(72))
    }
    @Test fun restorationFailureLeavesAutomaticSelected() {
        val mode = controller { error("Missing backup") }
        assertThrows(IllegalStateException::class.java) { mode.setAutomatic(71, false) }
        assertTrue(mode.isAutomatic(71))
        assertTrue(choices.isEmpty())
    }
    @Test fun activeManualFixOrQueuedWorkBlocksReenable() {
        choices[71] = false; manual += 71
        assertThrows(IllegalStateException::class.java) { controller().setAutomatic(71, true) }
        assertFalse(controller().isAutomatic(71))
        assertTrue(events.isEmpty())
    }
    @Test fun reenablePreparesNextLaunchAfterManualRestoration() {
        choices[71] = false
        controller().setAutomatic(71, true)
        assertEquals(listOf("prepare:71", "save:71:true"), events)
        assertTrue(controller().isAutomatic(71))
    }
    @Test fun busyGameCannotChangeModesOrRestoreFiles() {
        GameLocks.withLock("71") {
            assertThrows(IllegalStateException::class.java) { controller().setAutomatic(71, false) }
        }
        assertTrue(events.isEmpty())
    }
    @Test fun manualProvidersCannotApplyWhileAutomaticIsSelected() {
        assertThrows(IllegalStateException::class.java) { controller().requireManual(71) }
        controller().setAutomatic(71, false)
        controller().requireManual(71)
    }
    @Test fun launchPreparationBlocksModeChangesBeforeWineAcquiresItsLease() {
        val id = 771
        assertTrue(GameRuntimeLeases.beginLaunch(id))
        try {
            val mode = GameSetupModeController({ null }, { _, _ -> error("Must not write") }, { false },
                { error("Must not restore") }, isPreparing = GameRuntimeLeases::isPreparing)
            assertThrows(IllegalStateException::class.java) { mode.setAutomatic(id, false) }
        } finally { GameRuntimeLeases.release(id) }
        assertFalse(GameRuntimeLeases.isPreparing(id))
    }
}
