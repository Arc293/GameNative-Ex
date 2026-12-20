package app.gamenative.ex.ui

import org.junit.Assert.*
import org.junit.Test

class ToolLaunchOptionsTest {
    @Test fun configuredArgumentsCombineWithMatchingCatalogLaunch() {
        assertEquals(ToolLaunchOptions("--catalog --user", "bin"), ToolLaunchOptionsResolver.resolve(
            "bin/game.exe", "bin/game.exe", "--user", mapOf("bin/game.exe" to ToolLaunchOptions("--catalog", "bin"))))
    }
    @Test fun alternateExecutableDoesNotInheritWrongArgumentsOrDirectory() {
        assertEquals(ToolLaunchOptions(), ToolLaunchOptionsResolver.resolve(
            "other.exe", "game.exe", "--user", mapOf("game.exe" to ToolLaunchOptions("--catalog", "bin"))))
    }
    @Test fun windowsSeparatorsAndCaseMatchCatalog() {
        assertEquals(ToolLaunchOptions("--user", "bin"), ToolLaunchOptionsResolver.resolve(
            "bin/game.exe", "BIN\\GAME.EXE", "--user", mapOf("bin\\game.exe" to ToolLaunchOptions("", "bin"))))
    }
}
