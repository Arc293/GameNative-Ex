package app.gamenative.ex.clean

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CleanJobStoreTest {
    @Test
    fun durableSnapshotRecoversInterruptedButPreservesCompletedDepotAndCredentialsAreRedacted() {
        val dir = Files.createTempDirectory("clean-store").toFile()
        try {
            val secret = "ab".repeat(32)
            val depot =
                CleanDepot(
                    2,
                    "D",
                    "18446744073709551615",
                    "linux",
                    "64",
                    "Unknown",
                    50,
                    keyHex = secret,
                )
            assertFalse(depot.toString().contains(secret))
            val active =
                CleanDepotProgress(depot, 20, 50, CleanJobStatus.DOWNLOADING, "/destination/2")
            val done =
                active.copy(depot = depot.copy(depotId = 3), status = CleanJobStatus.COMPLETED)
            val store = CleanJobStore(dir)
            store.write(
                listOf(
                    CleanDownloadJob(
                        "job",
                        CleanGame(1, "Game"),
                        CleanSource.HUBCAP,
                        "public",
                        "/destination",
                        listOf(active, done),
                        CleanJobStatus.DOWNLOADING,
                    )
                )
            )
            val restored = CleanJobStore(dir).read().single()
            assertEquals(CleanJobStatus.PAUSED, restored.status)
            assertEquals(CleanJobStatus.PAUSED, restored.depots[0].status)
            assertEquals(CleanJobStatus.COMPLETED, restored.depots[1].status)
            assertEquals(depot.manifestId, restored.depots[0].depot.manifestId)
            assertEquals(secret, restored.depots[0].depot.suppliedKey())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun damagedHistoryIsRetainedWithoutExposingItsContents() {
        val dir = Files.createTempDirectory("clean-broken").toFile()
        try {
            java.io.File(dir, "jobs.json").writeText("broken secret-token")
            val store = CleanJobStore(dir)
            assertTrue(store.read().isEmpty())
            assertNotNull(store.recoveryMessage)
            assertFalse(store.recoveryMessage!!.contains("secret-token"))
            assertTrue(dir.listFiles()!!.any { it.name.startsWith("jobs-unreadable-") })
        } finally {
            dir.deleteRecursively()
        }
    }
}
