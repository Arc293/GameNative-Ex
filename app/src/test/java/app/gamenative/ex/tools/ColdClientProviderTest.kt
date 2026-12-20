package app.gamenative.ex.tools

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ColdClientProviderTest {
    private val temp = Files.createTempDirectory("coldclient-test").toFile()
    private val root = File(temp, "game").apply { mkdirs() }
    private val payload = File(temp, "payload").apply {
        mkdirs()
        listOf("steamclient.dll", "steamclient64.dll", "steamclient_loader_x64.exe").forEach { File(this, it).writeText(it) }
    }
    private val journal = FixJournal(File(temp, "journal"))
    private val target = FixTarget("42", root)
    private val provider = ColdClientProvider(journal)
    init { File(root, "bin").mkdirs(); File(root, "bin/game.exe").writeText("game") }
    @After fun cleanup() { temp.deleteRecursively() }
    private fun request(vararg options: Pair<String, String>) = FixRequest(target, payload, mapOf("executable" to "bin/game.exe") + options)

    @Test fun preservesArgumentsAndConfiguredWorkingDirectory() {
        provider.apply(request("launchArguments" to "--mode \"offline game\"", "workingDirectory" to ".", "language" to "french"))
        val ini = File(root, "ColdClientLoader.ini").readText()
        assertTrue(ini.contains("ExeCommandLine=--mode \"offline game\"\n"))
        assertTrue(ini.contains("ExeRunDir=.\n"))
        assertTrue(File(root, "steam_settings/configs.user.ini").readText().contains("language=french\n"))
    }
    @Test fun acceptsWindowsSeparatorsAndDefaultsToExecutableDirectory() {
        provider.apply(request("executable" to "bin\\game.exe"))
        val ini = File(root, "ColdClientLoader.ini").readText()
        assertTrue(ini.contains("Exe=bin\\game.exe\n"))
        assertTrue(ini.contains("ExeRunDir=bin\n"))
    }
    @Test fun injectsNestedPayloadAndRestoresOriginalFiles() {
        File(payload, "bundle/extra_dlls/x64").mkdirs()
        File(payload, "bundle/extra_dlls/x64/helper.dll").writeText("helper")
        File(root, "extra_dlls/x64").mkdirs()
        File(root, "extra_dlls/x64/helper.dll").writeText("original")
        val receipt = provider.apply(request("injectExtraDlls" to "true"))
        assertEquals("helper", File(root, "extra_dlls/x64/helper.dll").readText())
        assertTrue(File(root, "ColdClientLoader.ini").readText().contains("DllsToInjectFolder=extra_dlls\n"))
        provider.rollback(target, receipt.operationId)
        assertEquals("original", File(root, "extra_dlls/x64/helper.dll").readText())
        assertFalse(File(root, "ColdClientLoader.ini").exists())
    }
    @Test fun injectionIsOptInAndRequiresAnUnambiguousPayload() {
        provider.preview(request())
        assertThrows(IllegalArgumentException::class.java) { provider.preview(request("injectExtraDlls" to "true")) }
        listOf("one", "two").forEach { File(payload, "$it/extra_dlls").mkdirs(); File(payload, "$it/extra_dlls/helper.dll").writeText(it) }
        assertThrows(IllegalArgumentException::class.java) { provider.preview(request("injectExtraDlls" to "true")) }
    }
    @Test fun cleansOwnedDefaultPayloadAfterPreviewAndFailureButKeepsImports() {
        val owned = File(temp, "owned")
        val bundled = ColdClientProvider(journal) { payload.copyRecursively(owned); owned }
        bundled.preview(request().copy(payloadDirectory = null))
        assertFalse(owned.exists())
        assertThrows(IllegalArgumentException::class.java) {
            bundled.preview(request("injectExtraDlls" to "true").copy(payloadDirectory = null))
        }
        assertFalse(owned.exists())
        provider.preview(request())
        assertTrue(payload.isDirectory)
    }
    @Test fun rejectsInvalidArgumentsAndWorkingDirectoriesBeforeWriting() {
        for (options in listOf(
            arrayOf("launchArguments" to "ok\nAppId=99"),
            arrayOf("workingDirectory" to "../outside"),
            arrayOf("workingDirectory" to "missing"),
            arrayOf("workingDirectory" to "/"),
            arrayOf("language" to "english\nother=value"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { provider.apply(request(*options)) }
            assertFalse(File(root, "steamclient.dll").exists())
        }
    }
}
