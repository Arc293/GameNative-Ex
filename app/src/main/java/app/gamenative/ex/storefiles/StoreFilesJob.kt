package app.gamenative.ex.storefiles

import app.gamenative.data.GameSource
import kotlinx.serialization.Serializable

@Serializable
internal enum class StoreFilesStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }

@Serializable
internal data class StoreFilesJob(
    val id: String,
    val source: GameSource,
    val gameId: String,
    val title: String,
    val root: String,
    val output: String,
    val language: String = "english",
    val status: StoreFilesStatus = StoreFilesStatus.QUEUED,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val message: String = "",
) {
    val active: Boolean get() = status == StoreFilesStatus.QUEUED || status == StoreFilesStatus.DOWNLOADING
    fun recover(): StoreFilesJob = if (active) copy(status = StoreFilesStatus.PAUSED, message = "Interrupted; resume to continue") else this
}

