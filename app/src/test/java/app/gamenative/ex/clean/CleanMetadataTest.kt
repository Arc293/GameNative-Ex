package app.gamenative.ex.clean

import app.gamenative.data.DepotInfo
import app.gamenative.enums.OS
import app.gamenative.enums.OSArch
import java.util.EnumSet
import org.junit.Assert.*
import org.junit.Test

class CleanMetadataTest {
    @Test
    fun mapsWindowsLinuxAndUnknownWithoutFilteringOrFabricatedMetadata() {
        fun info(id: Int, os: OS) =
            DepotInfo(
                id,
                0,
                depotFromApp = 0,
                sharedInstall = false,
                osList = EnumSet.of(os),
                osArch = OSArch.Unknown,
                manifests = emptyMap(),
                encryptedManifests = emptyMap(),
            )
        val fixtures = listOf(info(1, OS.windows), info(1030303, OS.linux), info(3, OS.none))
        val result = fixtures.map { CleanDepotMetadata.map(12, it.depotId, it, "123", null) }
        assertEquals(listOf(1, 1030303, 3), result.map { it.depotId })
        assertEquals(listOf("windows", "linux", "Unknown"), result.map { it.platform })
        assertTrue(result.all { it.architecture == "Unknown" && it.language == "Unknown" })
        assertEquals("Unknown", CleanDepotMetadata.map(12, 4, null, "123", null).platform)
    }

    @Test
    fun safeNativeFailureExplainsSymlinksAndRedactsTokens() {
        assertEquals(
            "Destination filesystem does not support required symbolic links",
            CleanFailure.reason("symlink failed token=secret"),
        )
        assertFalse(
            CleanFailure.reason("CDN request rejected https://example?token=secret")
                .contains("secret")
        )
    }
}
