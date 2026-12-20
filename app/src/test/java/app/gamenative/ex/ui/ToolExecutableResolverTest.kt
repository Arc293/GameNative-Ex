package app.gamenative.ex.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolExecutableResolverTest {
    @get:Rule val temp = TemporaryFolder()
    private fun gameFile(root: File, path: String): File = File(root, path).apply { parentFile.mkdirs(); writeText("fixture") }

    @Test fun configuredExecutableWinsOverCatalogAndScan() {
        val root = temp.newFolder()
        gameFile(root, "bin/chosen.exe"); gameFile(root, "other.exe")
        val result = ToolExecutableResolver.resolve(root, "bin\\chosen.exe", listOf("other.exe"), listOf("other.exe"))
        assertEquals("bin/chosen.exe", result.selected)
    }
    @Test fun mapsWineDriveAndNativeAbsolutePathsToConfinedRelativePath() {
        val root = temp.newFolder()
        val exe = gameFile(root, "bin/game.exe")
        for (path in listOf(exe.absolutePath, "D:\\bin\\game.exe", "Z:" + exe.absolutePath)) {
            assertEquals("bin/game.exe", ToolExecutableResolver.resolve(root, path, emptyList(), emptyList(), mapOf("D" to root.path)).selected)
        }
    }
    @Test fun configuredMissingExecutableRequiresChoiceInsteadOfSilentlyReplacingIt() {
        val root = temp.newFolder(); gameFile(root, "other.exe")
        val result = ToolExecutableResolver.resolve(root, "missing.exe", listOf("other.exe"), listOf("other.exe"))
        assertEquals("", result.selected)
        assertEquals(listOf("other.exe"), result.choices)
        assertNotNull(result.message)
    }
    @Test fun singleExistingCatalogExecutableIsAutoSelected() {
        val root = temp.newFolder(); gameFile(root, "game.exe"); gameFile(root, "helper.exe")
        assertEquals("game.exe", ToolExecutableResolver.resolve(root, "", listOf("missing.exe", "game.exe"), listOf("helper.exe")).selected)
    }
    @Test fun multipleLaunchExecutablesRequireAChoice() {
        val root = temp.newFolder(); gameFile(root, "one.exe"); gameFile(root, "two.exe")
        val result = ToolExecutableResolver.resolve(root, "", listOf("one.exe", "two.exe"), emptyList())
        assertEquals("", result.selected)
        assertEquals(listOf("one.exe", "two.exe"), result.choices)
    }
    @Test fun localScanCanFindAGameWithoutCatalogMetadata() {
        val root = temp.newFolder(); gameFile(root, "game.exe"); gameFile(root, "unins000.exe"); gameFile(root, "UnityCrashHandler64.exe")
        assertEquals("game.exe", ToolExecutableResolver.resolve(root, "", emptyList(), listOf("game.exe", "unins000.exe", "UnityCrashHandler64.exe")).selected)
    }
    @Test fun refusesOutsideTraversalAndSymbolicLinkExecutables() {
        val root = temp.newFolder(); val outside = temp.newFile("outside.exe")
        Files.createSymbolicLink(File(root, "link.exe").toPath(), outside.toPath())
        for (path in listOf(outside.absolutePath, "../outside.exe", "link.exe", "C:\\outside.exe")) {
            val result = ToolExecutableResolver.resolve(root, path, emptyList(), listOf(path))
            assertEquals("", result.selected)
            assertTrue(result.choices.isEmpty())
        }
    }
    @Test fun doesNotSelectAnExecutableForAnUninstalledGame() {
        assertEquals("", ToolExecutableResolver.resolve(null, "game.exe", listOf("game.exe"), emptyList()).selected)
    }
    @Test fun acceptsAnAliasOfTheInstallationRoot() {
        val root = temp.newFolder(); gameFile(root, "bin/game.exe")
        val alias = File(temp.root, "alias")
        Files.createSymbolicLink(alias.toPath(), root.toPath())
        assertEquals("bin/game.exe", ToolExecutableResolver.resolve(root, File(alias, "bin/game.exe").path, emptyList(), emptyList()).selected)
    }
    @Test fun rejectsInternalDirectoryLinksIncludingALinkBackToTheRoot() {
        val root = temp.newFolder(); gameFile(root, "game.exe")
        val loop = File(root, "loop")
        Files.createSymbolicLink(loop.toPath(), root.toPath())
        assertEquals("", ToolExecutableResolver.resolve(root, File(loop, "game.exe").path, emptyList(), emptyList()).selected)
    }
}
