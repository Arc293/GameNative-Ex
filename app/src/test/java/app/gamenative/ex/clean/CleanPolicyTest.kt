package app.gamenative.ex.clean

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CleanPolicyTest {
    @Test
    fun providerKeepsLinuxAndUnknownAndPinsManifest() {
        val depots =
            listOf(
                CleanDepot(1, "Windows", "1", "windows", "64", "", 10),
                CleanDepot(1030303, "Linux", "18446744073709551615", "linux", "64", "", 20),
                CleanDepot(3, "Unknown", "3", "Unknown", "Unknown", "Unknown", null),
            )
        val discovery =
            CleanDiscovery(
                CleanGame(12, "A Game"),
                CleanSource.STEAM,
                "public",
                listOf("public"),
                depots,
            )
        val job = CleanPolicy.createJob(discovery, setOf(1030303, 3), "/destination", "job")
        assertEquals(listOf(1030303, 3), job.depots.map { it.depot.depotId })
        assertEquals("18446744073709551615", job.depots.first().depot.manifestId)
        assertEquals(
            "/destination/A Game_12/depot_1030303/18446744073709551615",
            job.depots.first().outputPath,
        )
    }

    @Test
    fun selectedUnavailableIsError() {
        val d =
            CleanDiscovery(
                CleanGame(1, "Game"),
                CleanSource.STEAM,
                "public",
                listOf("public"),
                listOf(
                    CleanDepot(
                        2,
                        "Depot",
                        "3",
                        "Unknown",
                        "Unknown",
                        "Unknown",
                        null,
                        "Access denied",
                    )
                ),
            )
        try {
            CleanPolicy.createJob(d, setOf(2), "/destination", "job")
            fail("must reject")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Access denied"))
        }
    }

    @Test
    fun interruptedJobsRecoverPausedWithPinnedManifest() {
        val depot = CleanDepot(2, "Depot", "123", "linux", "64", "", 30)
        val job =
            CleanDownloadJob(
                "job",
                CleanGame(1, "G"),
                CleanSource.STEAM,
                "public",
                "/destination",
                listOf(
                    CleanDepotProgress(
                        depot,
                        12,
                        30,
                        CleanJobStatus.DOWNLOADING,
                        "/destination/G_1/depot_2/123",
                    )
                ),
                CleanJobStatus.DOWNLOADING,
            )
        val restored = CleanPolicy.recover(job)
        assertEquals(CleanJobStatus.PAUSED, restored.status)
        assertEquals("123", restored.depots.single().depot.manifestId)
        assertEquals(12L, restored.depots.single().bytesDone)
    }

    @Test
    fun rejectsExistingUserContentsAndSymlinkAncestry() {
        val root = Files.createTempDirectory("clean-policy").toFile().canonicalFile
        try {
            File(root, "user").mkdir()
            File(root, "user/data").writeText("user")
            try {
                CleanPaths.claim(File(root, "user"), "job")
                fail("must reject user directory")
            } catch (_: IllegalArgumentException) {}
            val outside = Files.createTempDirectory("clean-outside").toFile().canonicalFile
            try {
                Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
                try {
                    CleanPaths.claim(File(root, "link/new"), "job")
                    fail("must reject symlink ancestry")
                } catch (_: IllegalArgumentException) {}
            } finally {
                outside.deleteRecursively()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun transactionPreflightsEveryDepotAndRollsBackFailedPersistence() {
        val root = Files.createTempDirectory("clean-transaction").toFile().canonicalFile
        try {
            val first = File(root, "game/depot_1/1")
            val conflict = File(root, "game/depot_2/2").apply { mkdirs() }
            File(conflict, "user").writeText("keep")
            try {
                CleanPaths.withClaims(listOf(first, conflict), "job") {}
                fail("conflict")
            } catch (_: IllegalArgumentException) {}
            assertFalse(first.exists())
            assertEquals("keep", File(conflict, "user").readText())
            try {
                CleanPaths.withClaims(listOf(first), "job") { error("disk full") }
                fail("save failure")
            } catch (_: IllegalStateException) {}
            assertFalse(first.exists())
            assertTrue(conflict.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun protectedOutputCannotDescendIntoInstalledGameFromChosenAncestor() {
        val root = Files.createTempDirectory("clean-protected").toFile().canonicalFile
        try {
            val installed = File(root, "Game_1").apply { mkdir() }
            try {
                CleanPaths.requireOutside(listOf(File(installed, "depot_2/3")), listOf(installed))
                fail("protected")
            } catch (_: IllegalArgumentException) {}
        } finally {
            root.deleteRecursively()
        }
    }
}
