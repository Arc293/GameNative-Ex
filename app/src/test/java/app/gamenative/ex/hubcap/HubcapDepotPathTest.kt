package app.gamenative.ex.hubcap

import org.junit.Assert.fail
import org.junit.Test

class HubcapDepotPathTest {
    @Test fun acceptsNormalWindowsAndUnixPaths() { HubcapDepotPath.validate("Game\\data\\file.bin"); HubcapDepotPath.validate("Game/data/file.bin") }
    @Test fun rejectsUnixEscape() = rejected("../outside")
    @Test fun rejectsWindowsEscape() = rejected("Game\\..\\outside")
    @Test fun rejectsDrivePath() = rejected("C:\\outside")
    @Test fun rejectsAbsolutePath() = rejected("/outside")
    @Test fun rejectsAlternateDataStream() = rejected("game.exe:payload")
    private fun rejected(path: String) { try { HubcapDepotPath.validate(path); fail("Expected path rejection") } catch (_: HubcapException) { } }
}
