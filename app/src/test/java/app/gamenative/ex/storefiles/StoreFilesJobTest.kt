package app.gamenative.ex.storefiles

import app.gamenative.data.GameSource
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class StoreFilesJobTest {
    private val job = StoreFilesJob("job", GameSource.GOG, "42", "Game", "/root", "/root/game")

    @Test fun inFlightJobsRequireExplicitResumeAfterRestart() {
        for (status in listOf(StoreFilesStatus.QUEUED, StoreFilesStatus.DOWNLOADING)) {
            val restored = job.copy(status = status, bytesDone = 123L).recover()
            assertEquals(StoreFilesStatus.PAUSED, restored.status)
            assertFalse(restored.active)
            assertEquals(123L, restored.bytesDone)
        }
    }

    @Test fun completedOrCancelledJobsDoNotRestart() {
        for (status in listOf(StoreFilesStatus.COMPLETED, StoreFilesStatus.CANCELLED, StoreFilesStatus.FAILED, StoreFilesStatus.PAUSED)) {
            val value = job.copy(status = status)
            assertEquals(value, value.recover())
            assertFalse(value.active)
        }
    }

    @Test fun savedJobRoundTripsAllFiveStoreSourcesWithoutCredentials() {
        val sources = listOf(GameSource.GOG, GameSource.EPIC, GameSource.AMAZON, GameSource.EA, GameSource.UBISOFT)
        val jobs = sources.map { job.copy(source = it, status = StoreFilesStatus.PAUSED, bytesDone = 99L, bytesTotal = 100L) }
        val json = Json.encodeToString(jobs)
        assertFalse(json.contains("token", ignoreCase = true))
        assertEquals(jobs, Json.decodeFromString<List<StoreFilesJob>>(json))
    }
}
