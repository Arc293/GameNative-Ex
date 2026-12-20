package app.gamenative.ex

import android.app.Application
import app.gamenative.data.DepotInfo
import app.gamenative.data.ManifestInfo
import app.gamenative.data.SteamApp
import app.gamenative.enums.OS
import app.gamenative.enums.OSArch
import app.gamenative.service.SteamService
import app.gamenative.ex.hubcap.HubcapDepot
import app.gamenative.ex.hubcap.ManifestBundle
import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import java.io.File
import java.util.EnumSet
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class ExManifestIntegrationTest {
    @get:Rule val temporary = TemporaryFolder()
    private val key = "ab".repeat(32)
    private val appId = 987654
    private val maxGid = "18446744073709551615"

    @Before fun setup() {
        ExIntegration.initialize(RuntimeEnvironment.getApplication())
        ExIntegration.clearPin(appId)
        installedFile().delete()
    }
    @After fun cleanup() {
        ExIntegration.clearPin(appId)
        installedFile().delete()
    }

    @Test fun overlayRetainsMissingMandatoryDepotForDownloaderToReject() {
        val base = SteamApp(id = appId, name = "Owned title", receivedPICS = true, depots = mapOf(
            11 to depot(11), 12 to depot(12), 13 to depot(13, shared = true), 14 to depot(14, dlc = 99),
        ))
        val result = ExIntegration.asSteamApp(bundle(11), base)
        assertEquals(setOf(11, 12), result.depots.keys)
        assertEquals(base.depots.getValue(12), result.depots.getValue(12))
        assertEquals("Owned title", result.name)
    }

    @Test fun suppliedManifestPreservesUnsignedGidAndSteamPlatformMetadata() {
        val original = depot(11).copy(language = "english", osArch = OSArch.Arch64)
        val result = ExIntegration.asSteamApp(bundle(11), SteamApp(id = appId, depots = mapOf(11 to original)))
        val selected = result.depots.getValue(11)
        assertEquals(maxGid, selected.manifests.getValue("public").gid.toULong().toString())
        assertEquals(4096L, selected.manifests.getValue("public").size)
        assertEquals("english", selected.language)
        assertEquals(OSArch.Arch64, selected.osArch)
        assertEquals(123L, original.manifests.getValue("public").gid)
    }

    @Test fun linuxOnlyProviderDepotDoesNotReplaceWindowsSelectionMetadata() {
        val linux = depot(11).copy(osList = EnumSet.of(OS.linux))
        // No file exists: unsupported platform entries must be filtered before loading their bytes.
        val bundle = ManifestBundle(appId, "Game", listOf(HubcapDepot(11, maxGid, key, "/nonexistent/manifest")))
        val result = ExIntegration.asSteamApp(bundle, SteamApp(id = appId, receivedPICS = true, depots = mapOf(11 to linux)))
        assertFalse(result.depots.getValue(11).isWindowsCompatible)
        assertEquals(123L, result.depots.getValue(11).manifests.getValue("public").gid)
    }

    @Test fun overlayDoesNotMutateOwnedMetadataOrLicenseFlags() {
        val base = SteamApp(id = appId, name = "Owned", ownerAccountId = listOf(42), receivedPICS = true, depots = mapOf(11 to depot(11)))
        val result = ExIntegration.asSteamApp(bundle(11), base)
        assertEquals(listOf(42), base.ownerAccountId)
        assertEquals(listOf(42), result.ownerAccountId)
        assertEquals(base.licenseFlags, result.licenseFlags)
        assertEquals(base.packageId, result.packageId)
        assertTrue(result.receivedPICS)
    }

    @Test fun verificationPinsPreviouslyInstalledBundleAndItsUnsignedIds() {
        val installed = bundle(11)
        write(installedFile(), Json.encodeToString(installed))
        val pinned = ExIntegration.pin(appId, forVerification = true)!!
        assertEquals(maxGid, pinned.depots.single().manifestId)
        assertEquals(installed.depots.single().manifestPath, pinned.depots.single().manifestPath)
        assertTrue(activeFile().isFile)
        assertSame(pinned, ExIntegration.bundle(appId))
    }

    @Test fun refreshingFallbackMetadataDoesNotRetainObsoleteProviderDepots() {
        val fallback = SteamApp(id = appId, receivedPICS = false, depots = mapOf(12 to depot(12)))
        val refreshed = ExIntegration.asSteamApp(bundle(11), fallback)
        assertEquals(setOf(11), refreshed.depots.keys)
    }

    @Test fun completedDownloadPreservesInstalledSelectionAndClearsActivePin() {
        val active = bundle(11)
        write(activeFile(), Json.encodeToString(active))
        ExIntegration.completePin(appId)
        assertFalse(activeFile().exists())
        val installed = Json.decodeFromString<ManifestBundle>(installedFile().readText())
        assertEquals(maxGid, installed.depots.single().manifestId)
        assertEquals(active.depots.single().manifestPath, installed.depots.single().manifestPath)
    }

    @Test fun corruptedPinErrorDoesNotExposeDepotKeyOrSerializationInput() {
        write(installedFile(), """{"depots":[{"depotKeyHex":"$key"}],broken}""")
        try {
            ExIntegration.pin(appId, forVerification = true)
            fail("Expected invalid pin to be rejected")
        } catch (error: IllegalStateException) {
            assertFalse(error.message.orEmpty().contains(key))
            assertNull(error.cause)
        }
    }

    @Test fun restoringSavesDoesNotSwitchOrdinarySteamLaunchToManagedMode() {
        val context = RuntimeEnvironment.getApplication()
        val root = temporary.newFolder()
        File(root, "save.dat").writeText("before")
        val target = app.gamenative.ex.tools.FixTarget(appId.toString(), root)
        val journal = ExIntegration.journal(context)
        val restore = journal.apply(target, "save-restore", mapOf("save.dat" to "after".toByteArray()))
        assertFalse(ExIntegration.hasExplicitFixes(context, appId))
        journal.rollback(target, restore.operationId)
        GameNativeSetup.controller(context).setAutomatic(appId, false)
        val fix = journal.apply(target, "goldberg", mapOf("steam_api64.dll" to byteArrayOf(1, 2)))
        assertTrue(ExIntegration.hasExplicitFixes(context, appId))
        journal.rollback(target, fix.operationId)
    }

    private fun depot(id: Int, shared: Boolean = false, dlc: Int = SteamService.INVALID_APP_ID) = DepotInfo(
        depotId = id, dlcAppId = dlc, depotFromApp = SteamService.INVALID_APP_ID, sharedInstall = shared,
        osList = EnumSet.of(OS.windows), osArch = OSArch.Unknown,
        manifests = mapOf("public" to ManifestInfo("public", 123L, 4096L, 4096L)), encryptedManifests = emptyMap(),
    )

    private fun bundle(depotId: Int): ManifestBundle {
        val file = temporary.newFile()
        DepotManifest().apply {
            depotID = depotId
            manifestGID = maxGid.toULong().toLong()
            files = arrayListOf(FileData("game.exe", ByteArray(20), mutableListOf(), EnumSet.noneOf(EDepotFileFlag::class.java), 4096L, ByteArray(20), ""))
        }.saveToFile(file.absolutePath)
        return ManifestBundle(appId, "Provider title", listOf(HubcapDepot(depotId, maxGid, key, file.absolutePath)), buildId = "123")
    }
    private fun activeFile() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "steamidra-downloads/$appId.json")
    private fun installedFile() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "steamidra-installed/$appId.json")
    private fun write(file: File, content: String) { file.parentFile!!.mkdirs(); file.writeText(content) }
}
