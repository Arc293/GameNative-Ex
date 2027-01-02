package app.gamenative.ex.storefiles

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoreFilesPathsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun outputIsSingleChildAndRetainsStoreIdentity() {
        val root = tmp.root
        val output = StoreFilesPaths.output(root, "../foo:bar\\baz", "GOG", "123")
        assertEquals(root.canonicalFile, output.canonicalFile.parentFile)
        assertTrue(output.name.endsWith("[GOG-123]"))
        assertFalse(output.name.contains('/'))
        assertNotEquals(output, StoreFilesPaths.output(root, "../foo:bar\\baz", "EPIC", "123"))
    }

    @Test fun existingFolderCannotBeClaimedOrOverwritten() {
        val root = tmp.root
        val output = StoreFilesPaths.output(root, "Game", "EPIC", "42")
        assertTrue(output.mkdir())
        val save = File(output, "save.dat").apply { writeText("existing") }
        assertThrows(Exception::class.java) { StoreFilesPaths.claimNew(output, "new") }
        assertEquals("existing", save.readText())
    }

    @Test fun protectedInstallAndAncestorCannotBeUsed() {
        val root = tmp.root
        val install = File(root, "Game [GOG-123]").apply { mkdir() }
        assertThrows(IllegalArgumentException::class.java) {
            StoreFilesPaths.validate(root, install, listOf(File(install, "already-installed")))
        }
        val nested = File(install, "export")
        assertThrows(IllegalArgumentException::class.java) {
            StoreFilesPaths.validate(install, nested, listOf(install))
        }
    }

    @Test fun claimResumeAndFinishKeepGameFilesOnly() {
        val root = tmp.root
        val output = StoreFilesPaths.output(root, "Game", "AMAZON", "531")
        StoreFilesPaths.validate(root, output, emptyList())
        StoreFilesPaths.claimNew(output, "owner")
        val file = File(output, "game.exe").apply { writeText("payload") }
        StoreFilesPaths.verifyClaim(output, "owner")
        assertThrows(IllegalArgumentException::class.java) { StoreFilesPaths.verifyClaim(output, "other") }
        StoreFilesPaths.finish(output, "owner")
        assertEquals(listOf("game.exe"), output.list()!!.toList())
        assertEquals("payload", file.readText())
    }

    @Test fun resumedFolderWithSymlinkIsRejectedWithoutTouchingTarget() {
        val output = StoreFilesPaths.output(tmp.root, "Game", "EA", "100")
        StoreFilesPaths.claimNew(output, "owner")
        val outside = tmp.newFile("outside.dat").apply { writeText("untouched") }
        Files.createSymbolicLink(File(output, "link").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { StoreFilesPaths.verifyClaim(output, "owner") }
        assertEquals("untouched", outside.readText())
    }

    @Test fun deletedOrRemountedFolderIsNotRecreatedOnResume() {
        val output = StoreFilesPaths.output(tmp.root, "Game", "UBISOFT", "4")
        StoreFilesPaths.claimNew(output, "owner")
        StoreFilesPaths.finish(output, "owner")
        assertTrue(output.delete())
        assertThrows(IllegalArgumentException::class.java) { StoreFilesPaths.verifyClaim(output, "owner") }
        assertFalse(output.exists())
    }

    @Test fun validatesIdAndRejectsRelativePath() {
        assertThrows(IllegalArgumentException::class.java) { StoreFilesPaths.output(tmp.root, "Game", "../GOG", "1") }
        assertThrows(IllegalArgumentException::class.java) { StoreFilesPaths.output(tmp.root, "Game", "GOG", "../1") }
        assertThrows(IllegalArgumentException::class.java) {
            StoreFilesPaths.validate(File("relative"), File("relative/game"), emptyList())
        }
    }
}
