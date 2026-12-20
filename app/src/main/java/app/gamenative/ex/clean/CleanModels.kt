package app.gamenative.ex.clean

import kotlinx.serialization.Serializable

@Serializable
enum class CleanSource {
    STEAM,
    HUBCAP,
}

@Serializable data class CleanGame(val appId: Int, val name: String)

@Serializable
data class CleanDepot(
    val depotId: Int,
    val name: String,
    val manifestId: String,
    val platform: String,
    val architecture: String,
    val language: String,
    val bytesTotal: Long?,
    val unavailableReason: String? = null,
    val owningAppId: Int = 0,
    val suppliedManifestPath: String? = null,
    private val keyHex: String? = null,
) {
    internal fun suppliedKey(): String? = keyHex

    override fun toString() =
        "CleanDepot(depotId=$depotId, manifestId=$manifestId, platform=$platform, unavailableReason=$unavailableReason)"
}

@Serializable
data class CleanDiscovery(
    val game: CleanGame,
    val source: CleanSource,
    val branch: String,
    val branches: List<String>,
    val depots: List<CleanDepot>,
)

@Serializable
enum class CleanJobStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED,
}

@Serializable
data class CleanDepotProgress(
    val depot: CleanDepot,
    val bytesDone: Long,
    val bytesTotal: Long?,
    val status: CleanJobStatus,
    val outputPath: String,
)

@Serializable
data class CleanDownloadJob(
    val id: String,
    val game: CleanGame,
    val source: CleanSource,
    val branch: String,
    val destination: String,
    val depots: List<CleanDepotProgress>,
    val status: CleanJobStatus,
    val message: String? = null,
)

internal object CleanPolicy {
    fun createJob(
        discovery: CleanDiscovery,
        selected: Set<Int>,
        destination: String,
        id: String,
    ): CleanDownloadJob {
        require(selected.isNotEmpty()) { "Select at least one depot" }
        require(discovery.depots.map { it.depotId }.containsAll(selected)) {
            "Unknown selected depot"
        }
        val depots =
            discovery.depots
                .filter { it.depotId in selected }
                .map {
                    require(it.unavailableReason == null) {
                        "Depot ${it.depotId}: ${it.unavailableReason}"
                    }
                    require(it.manifestId.toULongOrNull()?.let { gid -> gid != 0UL } == true) {
                        "Depot has no current manifest"
                    }
                    CleanDepotProgress(
                        it,
                        0,
                        it.bytesTotal,
                        CleanJobStatus.QUEUED,
                        CleanPaths.outputPath(destination, discovery.game, it),
                    )
                }
        return CleanDownloadJob(
            id,
            discovery.game,
            discovery.source,
            discovery.branch,
            destination,
            depots,
            CleanJobStatus.QUEUED,
        )
    }

    fun recover(job: CleanDownloadJob): CleanDownloadJob =
        if (job.status in setOf(CleanJobStatus.QUEUED, CleanJobStatus.DOWNLOADING))
            job.copy(
                status = CleanJobStatus.PAUSED,
                message = "Interrupted; resume explicitly",
                depots =
                    job.depots.map {
                        if (it.status == CleanJobStatus.COMPLETED) it
                        else it.copy(status = CleanJobStatus.PAUSED)
                    },
            )
        else job
}
