package app.gamenative.ex.tools

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class FixJournalTest {
    @Test fun rejectedRollbackGuardLeavesAppliedFilesAndHistoryIntact() {
        val target = FixTarget("42", temp())
        val journal = FixJournal(temp(), beforeRollback = { error("launching") })
        val operation = journal.apply(target, "test", mapOf("game.dll" to byteArrayOf(1)))
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, operation.operationId) }
        assertArrayEquals(byteArrayOf(1), File(target.root, "game.dll").readBytes())
        assertEquals("APPLIED", journal.history("42").single().state)
    }

    private fun temp() = Files.createTempDirectory("fix-journal-test").toFile()
    @Test fun rollbackRestoresOriginalAndDeletesNewFilesAfterReopen() {
        val game = temp(); val storage = temp()
        File(game, "steam_api64.dll").writeText("original")
        val target = FixTarget("42", game)
        val receipt = FixJournal(storage).apply(target, "goldberg", mapOf(
            "steam_api64.dll" to "patched".toByteArray(), "steam_settings/config.ini" to "new".toByteArray()))
        assertEquals("patched", File(game, "steam_api64.dll").readText())
        FixJournal(storage).rollback(target, receipt.operationId)
        assertEquals("original", File(game, "steam_api64.dll").readText())
        assertFalse(File(game, "steam_settings/config.ini").exists())
        assertFalse(File(game, "steam_settings").exists())
    }
    @Test fun refusesTraversalAndSymlinkParentsBeforeAnyMutation() {
        val game = temp(); val outside = temp(); val journal = FixJournal(temp()); val target = FixTarget("42", game)
        Files.createSymbolicLink(File(game, "link").toPath(), outside.toPath())
        for (path in listOf("../escape.dll", "/absolute.dll", "C:/escape.dll", "link/escape.dll", "safe/../../escape")) {
            assertThrows(IllegalArgumentException::class.java) { journal.apply(target, "test", mapOf(path to byteArrayOf(1))) }
        }
        assertTrue(outside.listFiles()!!.isEmpty())
    }
    @Test fun refusesProviderConflictsAndRollbackOverExternalUpdates() {
        val target = FixTarget("42", temp()); val journal = FixJournal(temp())
        val first = journal.apply(target, "one", mapOf("steam_api.dll" to "first".toByteArray()))
        assertThrows(IllegalStateException::class.java) { journal.apply(target, "two", mapOf("steam_api.dll" to "second".toByteArray())) }
        File(target.root, "steam_api.dll").writeText("updated by Steam")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, first.operationId) }
        assertEquals("updated by Steam", File(target.root, "steam_api.dll").readText())
    }
    @Test fun settingsTransferExcludesUnknownAndSecretFields() {
        val json = SettingsTransfer.export(mapOf("theme" to "dark", "refreshToken" to "secret", "apiKey" to "secret", "downloadConcurrency" to "2"))
        assertFalse(json.contains("secret"))
        assertEquals(mapOf("theme" to "dark", "downloadConcurrency" to "2"), SettingsTransfer.import(json))
        assertThrows(IllegalArgumentException::class.java) { SettingsTransfer.import("{\"version\":99,\"settings\":{}}") }
    }
    @Test fun saveRestoreRemovesOnlyNewFilesWithinSelectedFoldersAndCanBeRolledBack() {
        val target = FixTarget("43", temp()); val journal = FixJournal(temp()); val saves = SaveBackupService(temp(), journal)
        File(target.root, "saves").mkdir()
        File(target.root, "saves/slot.dat").writeText("saved")
        File(target.root, "game.exe").writeText("game")
        val id = saves.backup(target, listOf("saves"))
        File(target.root, "saves/slot.dat").writeText("later")
        File(target.root, "saves/new.dat").writeText("new")
        val restore = saves.restore(target, id)
        assertEquals("saved", File(target.root, "saves/slot.dat").readText())
        assertFalse(File(target.root, "saves/new.dat").exists())
        assertEquals("game", File(target.root, "game.exe").readText())
        journal.rollback(target, restore.operationId)
        assertEquals("later", File(target.root, "saves/slot.dat").readText())
        assertEquals("new", File(target.root, "saves/new.dat").readText())
    }
    @Test fun creamApiDeploysOriginalForwarderAndSelectedDlcConfigThenRollsBack() {
        val target = FixTarget("44", temp()); val journal = FixJournal(temp()); val payload = temp()
        File(target.root, "bin").mkdir()
        File(target.root, "bin/steam_api64.dll").writeText("original")
        File(payload, "steam_api64.dll").writeText("cream")
        val provider = DlcFixProvider("creamapi", journal)
        val request = FixRequest(target, payload, mapOf("dlcIds" to "45,46"))
        assertEquals(3, provider.preview(request).paths.size)
        val receipt = provider.apply(request)
        assertEquals("original", File(target.root, "bin/steam_api64_o.dll").readText())
        assertTrue(File(target.root, "bin/cream_api.ini").readText().contains("45=DLC_45"))
        provider.rollback(target, receipt.operationId)
        assertEquals("original", File(target.root, "bin/steam_api64.dll").readText())
        assertFalse(File(target.root, "bin/steam_api64_o.dll").exists())
    }
    @Test fun damagedBackupAbortsRollbackBeforeChangingAnyFile() {
        val target = FixTarget("45", temp()); val storage = temp(); val journal = FixJournal(storage)
        File(target.root, "one.dll").writeText("one"); File(target.root, "two.dll").writeText("two")
        val receipt = journal.apply(target, "test", mapOf("one.dll" to "patched one".toByteArray(), "two.dll" to "patched two".toByteArray()))
        File(storage, "${receipt.operationId}/backup/one.dll").writeText("corrupt")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, receipt.operationId) }
        assertEquals("patched one", File(target.root, "one.dll").readText())
        assertEquals("patched two", File(target.root, "two.dll").readText())
    }
    @Test fun interruptedApplyRecoveryRefusesUnrecognizedFileContent() {
        val target = FixTarget("46", temp()); val storage = temp(); val journal = FixJournal(storage)
        File(target.root, "game.dll").writeText("original")
        val receipt = journal.apply(target, "test", mapOf("game.dll" to "patched".toByteArray()))
        val manifest = File(storage, "${receipt.operationId}/operation.json")
        manifest.writeText(manifest.readText().replace("APPLIED", "PREPARED"))
        File(target.root, "game.dll").writeText("external update")
        assertThrows(IllegalStateException::class.java) { journal.rollback(target, receipt.operationId) }
        assertEquals("external update", File(target.root, "game.dll").readText())
    }
    @Test fun replacementAndRollbackPreserveFilePermissions() {
        val target = FixTarget("47", temp()); val journal = FixJournal(temp())
        val executable = File(target.root, "game.exe").apply { writeText("original") }
        val mode = java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")
        Files.setPosixFilePermissions(executable.toPath(), mode)
        val receipt = journal.apply(target, "test", mapOf("game.exe" to "replacement".toByteArray()))
        assertEquals(mode, Files.getPosixFilePermissions(executable.toPath()))
        journal.rollback(target, receipt.operationId)
        assertEquals(mode, Files.getPosixFilePermissions(executable.toPath()))
    }
    @Test fun importedPayloadRejectsLinksAndDlcRejectsConfigurationInjection() {
        val target = FixTarget("48", temp()); val journal = FixJournal(temp()); val payload = temp()
        val outside = File(temp(), "foreign.dll").apply { writeText("foreign") }
        Files.createSymbolicLink(File(payload, "steam_api.dll").toPath(), outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { ImportedFixProvider("online-fix", "Online Fix", journal).apply(FixRequest(target, payload)) }
        File(target.root, "steam_api.dll").writeText("original")
        assertThrows(IllegalArgumentException::class.java) {
            DlcFixProvider("creamapi", journal).apply(FixRequest(target, payload, mapOf("dlcIds" to "12\n[steam]\nunlockall=true")))
        }
        assertEquals("original", File(target.root, "steam_api.dll").readText())
        assertTrue(journal.history(target.gameId).isEmpty())
    }
    @Test fun rollbackCannotUseSameGameIdAgainstDifferentFolder() {
        val journal = FixJournal(temp()); val first = FixTarget("49", temp()); val second = FixTarget("49", temp())
        val receipt = journal.apply(first, "test", mapOf("game.dll" to "first".toByteArray()))
        File(second.root, "game.dll").writeText("second")
        assertThrows(IllegalStateException::class.java) { journal.rollback(second, receipt.operationId) }
        assertEquals("second", File(second.root, "game.dll").readText())
    }
    @Test fun steamlessUsesSafeStagingNameAndPreservesOriginalUntilOutputExists() {
        val journal = FixJournal(temp()); val target = FixTarget("50", temp()); val name = "game \"quoted\".exe"
        File(target.root, name).writeText("original")
        val provider = SteamlessProvider(journal, temp(), SteamlessRuntime { input ->
            assertEquals("input.exe", input.name)
            assertEquals("original", File(target.root, name).readText())
            File(input.parentFile, "input.exe.unpacked.exe").apply { writeText("unpacked") }
        })
        val receipt = provider.apply(FixRequest(target, options = mapOf("executable" to name)))
        assertEquals("unpacked", File(target.root, name).readText())
        provider.rollback(target, receipt.operationId)
        assertEquals("original", File(target.root, name).readText())
    }
    @Test fun managedLaunchUsesMappedDriveAndPreservesOnlyMatchingExecutableArguments() {
        val root = temp(); File(root, "bin").mkdir(); File(root, "bin/game.exe").writeText("game")
        val plan = ManagedGameLaunch.plan(root, "bin/game.exe", mapOf("Q" to root.path), false, "bin/game.exe", "--offline", "bin")
        assertEquals("\"Q:\\bin\\game.exe\" --offline", plan.arguments)
        assertEquals(File(root, "bin").canonicalFile, plan.workingDirectory.canonicalFile)
        val custom = ManagedGameLaunch.plan(root, "bin/game.exe", emptyMap(), false, "different.exe", "--wrong", "wrong")
        assertFalse(custom.arguments.contains("--wrong"))
        assertEquals(File(root, "bin").canonicalFile, custom.workingDirectory.canonicalFile)
        assertTrue(custom.arguments.startsWith("\"Z:"))
    }
    @Test fun managedColdClientLaunchUsesGameLocalLoaderAndRootWorkingDirectory() {
        val root = temp(); File(root, "steamclient_loader_x64.exe").writeText("loader")
        val plan = ManagedGameLaunch.plan(root, "bin/game.exe", mapOf("A" to root.path), true, "bin/game.exe", "--ignored", "bin")
        assertEquals("\"A:\\steamclient_loader_x64.exe\"", plan.arguments)
        assertEquals(root.canonicalFile, plan.workingDirectory.canonicalFile)
    }
    @Test fun coldLoaderDeploysArchitectureMatchedProxyBesideExecutableAndRollsBack() {
        val root = temp(); File(root, "bin").mkdir(); val payload = temp(); val journal = FixJournal(temp())
        val exe = ByteArray(128); exe[0] = 77; exe[1] = 90; exe[60] = 64
        exe[64] = 80; exe[65] = 69; exe[68] = 0x64; exe[69] = 0x86.toByte()
        File(root, "bin/game.exe").writeBytes(exe)
        listOf("coldloader_x64.dll", "version_x64.dll", "steamclient64.dll").forEach { File(payload, it).writeText(it) }
        val provider = ColdLoaderProvider(journal); val target = FixTarget("51", root)
        val receipt = provider.apply(FixRequest(target, payload, mapOf("executable" to "bin/game.exe")))
        assertEquals("version_x64.dll", File(root, "bin/version.dll").readText())
        assertTrue(File(root, "bin/coldloader.ini").readText().contains("SteamClient=steamclient64.dll"))
        assertFalse(File(root, "coldloader.dll").exists())
        provider.rollback(target, receipt.operationId)
        assertFalse(File(root, "bin/version.dll").exists())
        assertArrayEquals(exe, File(root, "bin/game.exe").readBytes())
    }
    @Test fun emulatorModesConflictEvenWhenTheyPatchDifferentDllPaths() {
        val journal = FixJournal(temp()); val target = FixTarget("52", temp())
        journal.apply(target, "goldberg", mapOf("steam_api.dll" to "regular".toByteArray()))
        assertThrows(IllegalStateException::class.java) {
            journal.apply(target, "coldclient", mapOf("steamclient.dll" to "client".toByteArray()))
        }
        assertFalse(File(target.root, "steamclient.dll").exists())
    }
    @Test fun runtimeLeaseRetainsExclusionAcrossRepeatedSetupAndReleasesOnExit() {
        val gameId = 88881
        GameRuntimeLeases.acquire(gameId)
        try {
            GameRuntimeLeases.acquire(gameId)
            assertTrue(GameRuntimeLeases.isActive(gameId))
            assertNull(GameLocks.tryAcquire(gameId.toString()))
        } finally { GameRuntimeLeases.release(gameId) }
        GameRuntimeLeases.release(gameId)
        val download = GameLocks.tryAcquire(gameId.toString())!!
        try { assertThrows(IllegalStateException::class.java) { GameRuntimeLeases.acquire(gameId) } }
        finally { download.close() }
        assertFalse(GameRuntimeLeases.isActive(gameId))
    }
    @Test fun goldbergWritesSelectedDlcConfigurationAndRollbackRestoresPreviousConfig() {
        val target = FixTarget("53", temp()); val journal = FixJournal(temp())
        File(target.root, "steam_api64.dll").writeText("original")
        File(target.root, "steam_settings").mkdir()
        File(target.root, "steam_settings/configs.app.ini").writeText("previous config")
        val provider = GoldbergProvider(journal) { "payload".toByteArray() }
        val receipt = provider.apply(FixRequest(target, options = mapOf("dlcIds" to "123,456")))
        val config = File(target.root, "steam_settings/configs.app.ini").readText()
        assertTrue(config.contains("[app::dlcs]\nunlock_all=0\n123=DLC_123\n456=DLC_456"))
        provider.rollback(target, receipt.operationId)
        assertEquals("previous config", File(target.root, "steam_settings/configs.app.ini").readText())
    }
    @Test fun interruptedRollbackRetainsConflictProtectionAndResumesFromMixedOriginalAndAppliedFiles() {
        val root = temp(); val storage = temp(); val target = FixTarget("54", root)
        File(root, "one.dll").writeText("original one"); File(root, "two.dll").writeText("original two")
        val journal = FixJournal(storage)
        val receipt = journal.apply(target, "first", mapOf("one.dll" to "patched one".toByteArray(), "two.dll" to "patched two".toByteArray()))
        val manifest = File(storage, "${receipt.operationId}/operation.json")
        manifest.writeText(manifest.readText().replace("APPLIED", "ROLLING_BACK"))
        File(root, "one.dll").writeText("original one")
        val reopened = FixJournal(storage)
        assertFalse(reopened.conflicts(target, "another", listOf("one.dll")).isEmpty())
        reopened.rollback(target, receipt.operationId)
        assertEquals("original one", File(root, "one.dll").readText())
        assertEquals("original two", File(root, "two.dll").readText())
        assertEquals("ROLLED_BACK", reopened.history(target.gameId).single().state)
    }
    @Test fun staleRollbackPreservesUpdatedDllAndRemovesUnchangedInjectedConfigThenAllowsReapply() {
        val root = temp(); val target = FixTarget("55", root); val journal = FixJournal(temp())
        File(root, "steam_api.dll").writeText("old original")
        val receipt = journal.apply(target, "goldberg", mapOf("steam_api.dll" to "patched".toByteArray(), "steam_settings/config.ini" to "injected".toByteArray()))
        journal.markUpdatesStale(target.gameId)
        File(root, "steam_api.dll").writeText("new game build")
        journal.rollback(target, receipt.operationId)
        assertEquals("new game build", File(root, "steam_api.dll").readText())
        assertFalse(File(root, "steam_settings/config.ini").exists())
        assertTrue(journal.history(target.gameId).single().note.contains("steam_api.dll"))
        val reapplied = journal.apply(target, "goldberg", mapOf("steam_api.dll" to "new patch".toByteArray()))
        journal.rollback(target, reapplied.operationId)
        assertEquals("new game build", File(root, "steam_api.dll").readText())
    }
    @Test fun interruptedStaleRollbackKeepsPreservationPolicyAndFinishesCleanup() {
        val root = temp(); val storage = temp(); val target = FixTarget("56", root); val journal = FixJournal(storage)
        File(root, "game.dll").writeText("old original")
        val receipt = journal.apply(target, "goldberg", mapOf("game.dll" to "patched".toByteArray(), "settings.ini" to "injected".toByteArray()))
        val manifest = File(storage, "${receipt.operationId}/operation.json")
        manifest.writeText(manifest.readText().replace("APPLIED", "ROLLING_BACK").replaceFirst("{", "{\"preserveNewerOnRollback\":true,\"preservedPaths\":[\"game.dll\"],"))
        File(root, "game.dll").writeText("new build")
        FixJournal(storage).rollback(target, receipt.operationId)
        assertEquals("new build", File(root, "game.dll").readText())
        assertFalse(File(root, "settings.ini").exists())
        assertEquals("ROLLED_BACK", FixJournal(storage).history(target.gameId).single().state)
    }
    @Test fun updatingGameDoesNotMarkSaveRestoreStaleOrReportItsPathsAsFixes() {
        val target = FixTarget("57", temp()); val journal = FixJournal(temp())
        journal.apply(target, "save-restore", mapOf("saves/slot.dat" to "save".toByteArray()))
        journal.apply(target, "goldberg", mapOf("game.dll" to "fix".toByteArray()))
        journal.markUpdatesStale(target.gameId)
        assertEquals("APPLIED", journal.history(target.gameId).first { it.providerId == "save-restore" }.state)
        assertEquals(setOf("game.dll"), journal.modifiedPaths(target.gameId))
    }
    @Test fun intactStaleRuntimeRemainsEligibleUntilItsDeployedFilesChange() {
        val target = FixTarget("58", temp()); val journal = FixJournal(temp())
        journal.apply(target, "coldclient", mapOf("steamclient.dll" to "payload".toByteArray(), "ColdClientLoader.ini" to "config".toByteArray()))
        journal.markUpdatesStale(target.gameId)
        assertEquals("coldclient", journal.runtimeOperations(target).single().providerId)
        File(target.root, "steamclient.dll").writeText("new build")
        assertTrue(journal.runtimeOperations(target).isEmpty())
    }
    @Test fun leaseExcludesMutationsUntilClosed() {
        val first = GameLocks.tryAcquire("unique-game")!!
        assertNull(GameLocks.tryAcquire("unique-game"))
        first.close(); first.close()
        val second = GameLocks.tryAcquire("unique-game")!!
        assertNull(GameLocks.tryAcquire("unique-game")); second.close()
    }
}
