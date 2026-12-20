package app.gamenative.ex.clean

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.gamenative.service.SteamService
import app.gamenative.service.download.GameDownloadService
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CleanDownloads private constructor(private val context: Context) {
    private val store = CleanJobStore(File(context.noBackupFilesDir, "clean-downloads"))
    private val provider = CleanProvider(context)
    private val lock = Any()
    private val commands = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableJobs = MutableStateFlow(store.read())
    val recoveryMessage: String?
        get() = store.recoveryMessage

    val jobs: StateFlow<List<CleanDownloadJob>> = mutableJobs.asStateFlow()
    private val running = mutableMapOf<String, Job>()

    suspend fun search(source: CleanSource, query: String): List<CleanGame> =
        withContext(Dispatchers.IO) { provider.search(source, query) }

    suspend fun discover(
        source: CleanSource,
        game: CleanGame,
        branch: String = "public",
        refresh: Boolean = false,
    ): CleanDiscovery =
        withContext(Dispatchers.IO) { provider.discover(source, game, branch, refresh) }

    suspend fun start(
        discovery: CleanDiscovery,
        selectedDepotIds: Set<Int>,
        destination: String,
    ): String =
        withContext(Dispatchers.IO) {
            commands.withLock {
                check(SteamService.isLoggedIn) { "Sign in to Steam before downloading" }
                val root = CleanPaths.destination(trustedDestination(destination))
                validateSeparateDestination(root)
                val job =
                    CleanPolicy.createJob(
                        discovery,
                        selectedDepotIds,
                        root.absolutePath,
                        UUID.randomUUID().toString(),
                    )
                validateSpace(job, root)
                synchronized(lock) {
                    require(
                        mutableJobs.value.none { old ->
                            old.depots.any { d -> job.depots.any { it.outputPath == d.outputPath } }
                        }
                    ) {
                        "A job already owns this depot destination"
                    }
                    validateSeparateDestination(root, job.depots.map { File(it.outputPath) })
                    CleanPaths.withClaims(job.depots.map { File(it.outputPath) }, job.id) {
                        publish(mutableJobs.value + job)
                    }
                }
                launchOrFail(job.id)
                job.id
            }
        }

    suspend fun resume(id: String) =
        withContext(Dispatchers.IO) {
            commands.withLock {
                check(SteamService.isLoggedIn) { "Sign in to Steam before downloading" }
                CleanCommandCompletion.finish {
                    synchronized(lock) { running[id] }?.cancelAndJoin()
                    update(id, CleanPolicy::recover)
                    val job = find(id)
                    require(job.status != CleanJobStatus.COMPLETED) { "Job is completed" }
                    val root = validateDestination(job)
                    validateSpace(job, root)
                    job.depots.forEach {
                        CleanPaths.claim(File(it.outputPath), id, allowCreate = false)
                    }
                    update(id) {
                        it.copy(
                            status = CleanJobStatus.QUEUED,
                            message = null,
                            depots =
                                it.depots.map { d ->
                                    if (d.status == CleanJobStatus.COMPLETED) d
                                    else d.copy(status = CleanJobStatus.QUEUED)
                                },
                        )
                    }
                    launchOrFail(id)
                }
            }
        }

    suspend fun pause(id: String) = stop(id, CleanJobStatus.PAUSED)

    suspend fun cancel(id: String) = stop(id, CleanJobStatus.CANCELLED)

    private suspend fun stop(id: String, status: CleanJobStatus) =
        withContext(Dispatchers.IO) {
            commands.withLock {
                CleanCommandCompletion.finish {
                    if (find(id).status == CleanJobStatus.COMPLETED) return@finish
                    synchronized(lock) { running[id] }?.cancelAndJoin()
                    if (find(id).status == CleanJobStatus.COMPLETED) return@finish
                    update(id) { job ->
                        job.copy(
                            status = status,
                            message =
                                if (status == CleanJobStatus.CANCELLED)
                                    "Cancelled; partial files retained"
                                else "Paused",
                            depots =
                                job.depots.map {
                                    if (it.status == CleanJobStatus.COMPLETED) it
                                    else it.copy(status = status)
                                },
                        )
                    }
                }
            }
        }

    /**
     * Meet Android's timeout deadline while native cancellation drains in the application scope.
     */
    internal fun pauseForTimeout() =
        synchronized(lock) {
            val interrupted =
                mutableJobs.value
                    .filter {
                        it.status == CleanJobStatus.QUEUED ||
                            it.status == CleanJobStatus.DOWNLOADING
                    }
                    .map { it.id }
                    .toSet()
            publish(
                mutableJobs.value.map {
                    if (it.id in interrupted)
                        CleanPolicy.recover(it)
                            .copy(
                                message =
                                    "Paused because Android's background transfer time limit was reached"
                            )
                    else it
                }
            )
            interrupted.forEach { running[it]?.cancel() }
        }

    private fun launchOrFail(id: String) {
        try {
            launch(id)
        } catch (e: Exception) {
            update(id) {
                it.copy(
                    status = CleanJobStatus.FAILED,
                    message =
                        "Android could not start the download service; keep the app open and resume",
                )
            }
            throw IllegalStateException(
                "Android could not start the download service; keep the app open and resume"
            )
        }
    }

    private fun launch(id: String) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, CleanDownloadForegroundService::class.java),
        )
        val task =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    GameDownloadService.withManualSlot(context, id) {
                        update(id) { it.copy(status = CleanJobStatus.DOWNLOADING, message = null) }
                        for (depot in find(id).depots) {
                            ensureActive()
                            if (depot.status == CleanJobStatus.COMPLETED) continue
                            val job = find(id)
                            val root = validateDestination(job)
                            validateSpace(job, root)
                            CleanPaths.claim(File(depot.outputPath), id, allowCreate = false)
                            updateDepot(id, depot.depot.depotId) {
                                it.copy(status = CleanJobStatus.DOWNLOADING)
                            }
                            GameDownloadService.manual.downloadCleanDepot(
                                job.game.appId,
                                job.branch,
                                depot.depot,
                                depot.outputPath,
                            ) { done, total ->
                                updateDepot(id, depot.depot.depotId) {
                                    it.copy(
                                        bytesDone = maxOf(it.bytesDone, done),
                                        bytesTotal = total.takeIf { it > 0 } ?: it.bytesTotal,
                                    )
                                }
                            }
                            ensureActive()
                            updateDepot(id, depot.depot.depotId) {
                                it.copy(
                                    status = CleanJobStatus.COMPLETED,
                                    bytesDone = it.bytesTotal ?: it.bytesDone,
                                )
                            }
                        }
                        update(id) {
                            it.copy(
                                status = CleanJobStatus.COMPLETED,
                                message = "Clean files downloaded",
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    update(id) { job ->
                        job.copy(
                            status = CleanJobStatus.FAILED,
                            message = CleanFailure.reason(e.message),
                            depots =
                                job.depots.map {
                                    if (it.status == CleanJobStatus.COMPLETED) it
                                    else it.copy(status = CleanJobStatus.FAILED)
                                },
                        )
                    }
                } finally {
                    synchronized(lock) { running.remove(id) }
                }
            }
        synchronized(lock) { running[id] = task }
        task.start()
    }

    private fun trustedDestination(path: String): String {
        val dedicated = File(context.filesDir, "CleanFiles")
        val requested = File(path).absoluteFile
        if (
            requested
                .toPath()
                .normalize()
                .startsWith(dedicated.absoluteFile.toPath().normalize()) ||
                requested.toPath().normalize().startsWith(dedicated.canonicalFile.toPath())
        ) {
            require(requested.canonicalFile.toPath().startsWith(dedicated.canonicalFile.toPath())) {
                "App storage destination escapes CleanFiles"
            }
            return requested.canonicalPath
        }
        return path
    }

    private fun validateSeparateDestination(root: File, outputs: List<File> = emptyList()) {
        val candidates = listOf(root) + outputs
        val dedicated = File(context.filesDir, "CleanFiles").canonicalFile.toPath()
        val outsideDedicated =
            candidates.filterNot { it.canonicalFile.toPath().startsWith(dedicated) }
        CleanPaths.requireOutside(outsideDedicated, listOf(context.dataDir))
        val normalRoots = SteamService.allInstallPaths.map(::File)
        val importedRoots =
            try {
                SteamService.getAllInstalledApps().orEmpty().mapNotNull {
                    it.customInstallPath.takeIf(String::isNotBlank)?.let(::File)
                }
            } catch (_: Exception) {
                error("Installed game locations are unavailable; reconnect Steam and retry")
            }
        val installed = normalRoots + importedRoots
        CleanPaths.requireOutside(candidates, installed)
    }

    private fun validateDestination(job: CleanDownloadJob): File {
        val root = CleanPaths.destination(job.destination)
        validateSeparateDestination(root, job.depots.map { File(it.outputPath) })
        job.depots.forEach { CleanPaths.claim(File(it.outputPath), job.id, allowCreate = false) }
        return root
    }

    private fun validateSpace(job: CleanDownloadJob, root: File) {
        val remaining =
            job.depots
                .filter { it.status != CleanJobStatus.COMPLETED }
                .sumOf { ((it.bytesTotal ?: 0) - it.bytesDone).coerceAtLeast(0) }
        require(root.usableSpace >= remaining) { "Insufficient free space at destination" }
    }

    private fun find(id: String) =
        synchronized(lock) {
            mutableJobs.value.firstOrNull { it.id == id } ?: error("Unknown download job")
        }

    private fun updateDepot(
        id: String,
        depotId: Int,
        change: (CleanDepotProgress) -> CleanDepotProgress,
    ) =
        update(id) { job ->
            job.copy(
                depots = job.depots.map { if (it.depot.depotId == depotId) change(it) else it }
            )
        }

    private fun update(id: String, change: (CleanDownloadJob) -> CleanDownloadJob) =
        synchronized(lock) {
            publish(mutableJobs.value.map { if (it.id == id) change(it) else it })
        }

    private var lastPersist = 0L

    private fun publish(value: List<CleanDownloadJob>) {
        val now = System.currentTimeMillis()
        val statusChange =
            value.map { it.status to it.depots.map { d -> d.status } } !=
                mutableJobs.value.map { it.status to it.depots.map { d -> d.status } }
        if (statusChange || now - lastPersist >= 1000) {
            store.write(value)
            lastPersist = now
        }
        mutableJobs.value = value
    }

    companion object {
        @Volatile private var instance: CleanDownloads? = null

        fun get(context: Context): CleanDownloads =
            instance
                ?: synchronized(this) {
                    instance ?: CleanDownloads(context.applicationContext).also { instance = it }
                }
    }
}
