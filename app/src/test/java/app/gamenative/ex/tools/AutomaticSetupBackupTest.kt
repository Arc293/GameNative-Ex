package app.gamenative.ex.tools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutomaticSetupBackupTest {
    @get:Rule val temp = TemporaryFolder()
    private val selected: (String, String) -> Boolean = { _, p -> p.endsWith(".exe") || p.endsWith(".dll") || p.startsWith("steam_settings/") }
    private fun write(root: File, path: String, value: String): File = File(root, path).apply { parentFile.mkdirs(); writeText(value) }
    private fun rejected(block: () -> Unit) { assertTrue(runCatching(block).isFailure) }

    @Test fun reinstallRemovingGeneratedFilesAllowsFreshSetup() {
        val root = temp.newFolder(); val backup = AutomaticSetupBackup(temp.newFolder()); val roots = mapOf("game" to root)
        backup.begin(roots, selected).also { write(root, "loader.dll", "generated"); it.finish() }
        File(root, "loader.dll").delete()
        backup.begin(roots, selected).also { write(root, "loader.dll", "new setup"); it.finish() }
        backup.restore(roots)
        assertFalse(File(root, "loader.dll").exists())
        assertFalse(backup.hasSnapshot())
    }

    @Test fun partialReinstallStillRestoresRemainingSetup() {
        val root = temp.newFolder(); val backup = AutomaticSetupBackup(temp.newFolder()); val roots = mapOf("game" to root)
        write(root, "game.exe", "original")
        backup.begin(roots, selected).also {
            write(root, "game.exe", "patched"); write(root, "loader.dll", "generated"); it.finish()
        }
        File(root, "loader.dll").delete()
        backup.restore(roots)
        assertEquals("original", File(root, "game.exe").readText())
        assertFalse(backup.hasSnapshot())
    }

    @Test fun restoredOriginalCanBeCapturedAgainWithoutLosingUndo() {
        val root = temp.newFolder(); val backup = AutomaticSetupBackup(temp.newFolder()); val roots = mapOf("game" to root)
        write(root, "game.exe", "original")
        backup.begin(roots, selected).also { write(root, "game.exe", "patched"); it.finish() }
        write(root, "game.exe", "original")
        backup.begin(roots, selected).also { write(root, "game.exe", "new patch"); it.finish() }
        backup.restore(roots)
        assertEquals("original", File(root, "game.exe").readText())
    }

    @Test fun missingGeneratedFileDoesNotHideAnotherExternallyChangedFile() {
        val root = temp.newFolder(); val store = temp.newFolder(); val backup = AutomaticSetupBackup(store); val roots = mapOf("game" to root)
        write(root, "game.exe", "original")
        backup.begin(roots, selected).also {
            write(root, "loader.dll", "generated"); write(root, "game.exe", "patched"); it.finish()
        }
        File(root, "loader.dll").delete(); write(root, "game.exe", "new game version")
        val manifest = File(store, "snapshot.json").readText()
        rejected { backup.begin(roots, selected) }; rejected { backup.restore(roots) }
        assertEquals(manifest, File(store, "snapshot.json").readText())
        assertEquals("new game version", File(root, "game.exe").readText())
    }

    @Test fun restoresOriginalsAndRemovesGeneratedFilesLeavingSaves() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        write(root, "game.exe", "original"); write(root, "save.dat", "save")
        val capture = backup.begin(roots, selected)
        write(root, "game.exe", "patched"); write(root, "steam_settings/app.txt", "generated"); write(root, "save.dat", "new save")
        capture.finish(); assertTrue(backup.hasSnapshot())
        backup.restore(roots)
        assertEquals("original", File(root, "game.exe").readText()); assertFalse(File(root, "steam_settings").exists())
        assertEquals("new save", File(root, "save.dat").readText()); assertFalse(backup.hasSnapshot()); backup.restore(roots)
    }

    @Test fun repeatedCapturesKeepOriginalsButRefreshUntouchedUpdatedFiles() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        write(root, "game.exe", "original"); write(root, "other.exe", "old")
        backup.begin(roots, selected).also { write(root, "game.exe", "patch1"); it.finish() }
        write(root, "other.exe", "updated")
        backup.begin(roots, selected).also { write(root, "game.exe", "patch2"); write(root, "other.exe", "patched"); it.finish() }
        backup.restore(roots)
        assertEquals("original", File(root, "game.exe").readText()); assertEquals("updated", File(root, "other.exe").readText())
    }

    @Test fun externallyChangedFilesRejectRestoreBeforeAnyChanges() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        write(root, "a.exe", "a"); write(root, "z.exe", "z")
        backup.begin(roots, selected).also { write(root, "a.exe", "patch"); write(root, "z.exe", "patch"); it.finish() }
        write(root, "z.exe", "external")
        rejected { backup.restore(roots) }; rejected { backup.begin(roots, selected) }
        assertEquals("patch", File(root, "a.exe").readText()); assertTrue(backup.hasSnapshot())
    }

    @Test fun pendingCaptureAndChangedRootFailClosed() {
        val root = temp.newFolder("game"); val store = temp.newFolder("backup"); val backup = AutomaticSetupBackup(store); val roots = mapOf("game" to root)
        write(root, "game.exe", "original"); val capture = backup.begin(roots, selected)
        rejected { AutomaticSetupBackup(store).restore(roots) }; rejected { backup.begin(roots, selected) }
        capture.finish()
        rejected { backup.restore(mapOf("game" to temp.newFolder("other"))) }
    }

    @Test fun corruptBackupAndSymlinkTargetsFailClosed() {
        val root = temp.newFolder("game"); val store = temp.newFolder("backup"); val backup = AutomaticSetupBackup(store); val roots = mapOf("game" to root)
        write(root, "game.exe", "unique original")
        backup.begin(roots, selected).also { write(root, "game.exe", "patch"); it.finish() }
        val blob = store.walkTopDown().first { it.isFile && it.readText() == "unique original" }; blob.writeText("corrupt")
        rejected { backup.restore(roots) }; assertEquals("patch", File(root, "game.exe").readText())
        File(root, "game.exe").delete(); Files.createSymbolicLink(File(root, "game.exe").toPath(), temp.newFile("outside").toPath())
        rejected { backup.restore(roots) }
    }

    @Test fun deletedOriginalIsRestoredAndNewUnrelatedFilesArePreserved() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        write(root, "game.exe", "original")
        backup.begin(roots, selected).also { File(root, "game.exe").delete(); write(root, "new-save.dat", "save"); it.finish() }
        backup.restore(roots); assertEquals("original", File(root, "game.exe").readText()); assertTrue(File(root, "new-save.dat").exists())
    }
    @Test fun restoresExecutableFlagAndTimestamp() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        val original = write(root, "game.exe", "original"); original.setExecutable(true); original.setLastModified(123456000L)
        backup.begin(roots, selected).also { write(root, "game.exe", "patch"); original.setExecutable(false); it.finish() }
        backup.restore(roots); assertEquals(123456000L, original.lastModified()); assertTrue(original.canExecute())
    }

    @Test fun unrelatedEmptyDirectoriesCreatedDuringSetupArePreserved() {
        val root = temp.newFolder("game"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("game" to root)
        backup.begin(roots, selected).also {
            write(root, "steam_settings/generated.txt", "generated")
            File(root, "my-saves/empty").mkdirs()
            it.finish()
        }
        backup.restore(roots)
        assertTrue(File(root, "my-saves/empty").isDirectory)
        assertFalse(File(root, "steam_settings").exists())
    }

    @Test fun restorationCanResumeAfterAnInterruptedPartialRestore() {
        val root = temp.newFolder("game"); val store = temp.newFolder("backup"); val backup = AutomaticSetupBackup(store); val roots = mapOf("game" to root)
        write(root, "a.exe", "original a"); write(root, "z.exe", "original z")
        backup.begin(roots, selected).also { write(root, "a.exe", "patched"); write(root, "z.exe", "patched"); it.finish() }
        val manifest = File(store, "snapshot.json")
        manifest.writeText(manifest.readText().replace("READY", "RESTORING"))
        write(root, "a.exe", "original a")
        AutomaticSetupBackup(store).restore(roots)
        assertEquals("original a", File(root, "a.exe").readText()); assertEquals("original z", File(root, "z.exe").readText())
        assertFalse(backup.hasSnapshot())
    }

    @Test fun traversalFilterSkipsUnrelatedSteamDataIncludingLinks() {
        val root = temp.newFolder("steam"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("steam" to root)
        write(root, "userdata/ignore.exe", "save")
        Files.createSymbolicLink(File(root, "userdata/link").toPath(), temp.newFolder("outside").toPath())
        backup.begin(roots, selected, descend = { _, path -> path != "userdata" }).also {
            write(root, "steam_settings/generated.txt", "generated")
            write(root, "userdata/ignore.exe", "new save")
            it.finish()
        }
        backup.restore(roots)
        assertEquals("new save", File(root, "userdata/ignore.exe").readText())
    }

    @Test fun changedParentTypeIsRejectedBeforeRestoringOtherFiles() {
        val root = temp.newFolder("game"); val store = temp.newFolder("backup"); val backup = AutomaticSetupBackup(store); val roots = mapOf("game" to root)
        write(root, "a.exe", "original"); write(root, "deep/z.exe", "original")
        backup.begin(roots, selected).also {
            write(root, "a.exe", "patch"); File(root, "deep/z.exe").delete(); it.finish()
        }
        File(root, "deep").delete(); write(root, "deep", "external file")
        rejected { backup.restore(roots) }
        assertTrue(File(store, "snapshot.json").readText().contains("READY"))
        assertEquals("patch", File(root, "a.exe").readText())
    }

    @Test fun generatedApprovedLinkIsRemovedWithoutFollowingTarget() {
        val root = temp.newFolder("steam"); val outside = temp.newFolder("outside"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("steam" to root)
        write(outside, "save.dat", "save")
        backup.begin(roots, selected = { _, _ -> false }, selectedLink = { _, p -> p == "common/game" }).also {
            File(root, "common").mkdirs()
            Files.createSymbolicLink(File(root, "common/game").toPath(), outside.toPath())
            it.finish()
        }
        backup.restore(roots)
        assertFalse(Files.isSymbolicLink(File(root, "common/game").toPath()))
        assertEquals("save", File(outside, "save.dat").readText())
    }

    @Test fun originalApprovedLinkTargetIsRestoredAndExternalRetargetingRejected() {
        val root = temp.newFolder("steam"); val outside = temp.newFolder("outside"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("steam" to root)
        val link = File(root, "game").toPath()
        Files.createSymbolicLink(link, java.nio.file.Paths.get("missing-original"))
        backup.begin(roots, selected = { _, _ -> false }, selectedLink = { _, p -> p == "game" }).also {
            Files.delete(link); Files.createSymbolicLink(link, outside.toPath()); it.finish()
        }
        Files.delete(link); Files.createSymbolicLink(link, java.nio.file.Paths.get("external"))
        rejected { backup.restore(roots) }
        assertEquals("external", Files.readSymbolicLink(link).toString())
        Files.delete(link); Files.createSymbolicLink(link, outside.toPath())
        backup.restore(roots)
        assertEquals("missing-original", Files.readSymbolicLink(link).toString())
    }

    @Test fun approvedLinkCannotEscapeThroughSymlinkParent() {
        val root = temp.newFolder("steam"); val outside = temp.newFolder("outside"); val backup = AutomaticSetupBackup(temp.newFolder("backup"))
        Files.createSymbolicLink(File(root, "common").toPath(), outside.toPath())
        rejected { backup.begin(mapOf("steam" to root), selected = { _, _ -> false }, selectedLink = { _, p -> p == "common/game" }) }
    }

    @Test fun approvedLinkReplacingRegularFileRestoresFileEvenWithMatchingDigest() {
        val root = temp.newFolder("steam"); val backup = AutomaticSetupBackup(temp.newFolder("backup")); val roots = mapOf("steam" to root)
        val original = "symlink\u0000target"
        val file = write(root, "game", original)
        backup.begin(roots, selected = { _, _ -> false }, selectedLink = { _, p -> p == "game" }).also {
            file.delete(); Files.createSymbolicLink(file.toPath(), java.nio.file.Paths.get("target")); it.finish()
        }
        backup.restore(roots)
        assertFalse(Files.isSymbolicLink(file.toPath()))
        assertEquals(original, file.readText())
    }

}
