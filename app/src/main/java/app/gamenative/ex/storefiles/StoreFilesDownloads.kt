package app.gamenative.ex.storefiles

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.gamenative.data.DownloadInfo
import app.gamenative.data.GameSource
import app.gamenative.data.LibraryItem
import app.gamenative.service.download.GameDownloadService
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber

/** Independent downloads share bandwidth slots but never enter the library's installation queue. */
internal class StoreFilesDownloads private constructor(private val context: Context) {
    private val transfer = StoreFilesTransfer(context)
    private val prefs = context.getSharedPreferences("ex_store_files_jobs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val commands = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var readError = false
    val historyError: String? get() = if (readError) "Download history could not be read. Existing files were preserved." else null
    private val state = MutableStateFlow(readJobs())
    val jobs = state.asStateFlow()
    private data class Running(val job: Job, val info: DownloadInfo)
    private val running = mutableMapOf<String, Running>()
    private val lastProgress = mutableMapOf<String, Long>()

    private fun readJobs(): List<StoreFilesJob> {
        val saved = prefs.getString("jobs", null) ?: return emptyList()
        return try {
            json.decodeFromString<List<StoreFilesJob>>(saved).map { it.recover() }
        } catch (e: Exception) {
            readError = true
            Timber.w(e, "Store file download history could not be decoded")
            emptyList()
        }
    }

    private fun publish(value: List<StoreFilesJob>, persist: Boolean = true) {
        check(!readError) { "Download history is unavailable; existing files were preserved" }
        if (persist) check(prefs.edit().putString("jobs", json.encodeToString(value)).commit()) { "Cannot save download history" }
        state.value = value
    }

    private fun find(id: String): StoreFilesJob = state.value.firstOrNull { it.id == id }
        ?: error("Unknown download")

    private fun update(id: String, persist: Boolean = true, transform: (StoreFilesJob) -> StoreFilesJob) =
        synchronized(lock) { publish(state.value.map { if (it.id == id) transform(it) else it }, persist) }

    suspend fun start(item: LibraryItem, destination: String, language: String = "english") = withContext(Dispatchers.IO) {
        commands.withLock {
            require(supports(item.gameSource) && !item.isRecommended) { "Choose a game from your owned library" }
            val gameId = item.gameSource.idOf(item.appId)
            val root = File(destination.trim())
            val output = StoreFilesPaths.output(root, item.name, item.gameSource.name, gameId)
            StoreFilesPaths.validate(root, output, transfer.protectedPaths())
            val job = StoreFilesJob(UUID.randomUUID().toString(), item.gameSource, gameId, item.name, root.canonicalPath, output.canonicalPath, language)
            synchronized(lock) {
                check(!readError)
                require(state.value.none { it.output == job.output }) { "A download already owns this folder; resume it or choose another destination" }
                StoreFilesPaths.claimNew(output, job.id)
                try {
                    publish(state.value + job)
                } catch (e: Exception) {
                    runCatching { StoreFilesPaths.finish(output, job.id); output.delete() }
                    throw e
                }
            }
            launchOrFail(job.id)
        }
    }

    suspend fun resume(id: String) = withContext(Dispatchers.IO) {
        commands.withLock {
            val job = find(id)
            require(!job.active && job.status != StoreFilesStatus.COMPLETED) { "Download is already active or complete" }
            synchronized(lock) { running[id] }?.job?.join()
            validate(job)
            update(id) { it.copy(status = StoreFilesStatus.QUEUED, message = "") }
            launchOrFail(id)
        }
    }

    suspend fun pause(id: String) = stop(id, StoreFilesStatus.PAUSED)
    suspend fun cancel(id: String) = stop(id, StoreFilesStatus.CANCELLED)

    private suspend fun stop(id: String, status: StoreFilesStatus) = withContext(Dispatchers.IO) {
        commands.withLock {
            val run = synchronized(lock) {
                if (find(id).status == StoreFilesStatus.COMPLETED) return@withLock
                update(id) { it.copy(status = status, message = "Partial files kept in the selected folder") }
                running[id]?.also { it.info.setActive(false); it.job.cancel() }
            }
            run?.job?.join()
        }
    }

    /** Android background data-sync limit; retain partial downloads and release native workers. */
    fun pauseForTimeout() = synchronized(lock) {
        val active = state.value.filter { it.active }.map { it.id }.toSet()
        publish(state.value.map {
            if (it.id in active) it.copy(status = StoreFilesStatus.PAUSED, message = "Android background transfer limit reached; resume to continue") else it
        })
        active.forEach { running[it]?.let { run -> run.info.setActive(false); run.job.cancel() } }
    }

    private suspend fun validate(job: StoreFilesJob) {
        val root = File(job.root)
        val output = File(job.output)
        StoreFilesPaths.validate(root, output, transfer.protectedPaths())
        StoreFilesPaths.verifyClaim(output, job.id)
    }

    private fun launchOrFail(id: String) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, StoreFilesForegroundService::class.java))
            launch(id)
        } catch (e: Exception) {
            update(id) { it.copy(status = StoreFilesStatus.FAILED, message = "Could not start download; keep the app open and retry") }
            throw e
        }
    }

    private fun launch(id: String) {
        val info = DownloadInfo(gameId = find(id).gameId.toIntOrNull() ?: 0, downloadingAppIds = CopyOnWriteArrayList())
        info.setActive(true)
        val listener: (Float) -> Unit = {
            synchronized(lock) {
                val now = System.currentTimeMillis()
                if (find(id).active && now - (lastProgress[id] ?: 0) >= 500) {
                    lastProgress[id] = now
                    update(id, persist = false) {
                        it.copy(bytesDone = info.getBytesDownloaded().coerceAtLeast(0),
                            bytesTotal = info.getTotalExpectedBytes().coerceAtLeast(0),
                            message = info.getCurrentStatusMessage())
                    }
                }
            }
        }
        val task = scope.launch(start = CoroutineStart.LAZY) {
            info.addProgressListener(listener)
            try {
                GameDownloadService.withManualSlot(context, "store-files-$id") {
                    val job = find(id)
                    validate(job)
                    ensureActive()
                    update(id) { it.copy(status = StoreFilesStatus.DOWNLOADING, message = "Preparing download") }
                    // Managers use the ordinary authenticated CDN pipelines. They must never
                    // register an install, sync saves, install fixes or touch a container here.
                    transfer.download(job, File(job.output), info)
                    ensureActive()
                    synchronized(lock) {
                        check(find(id).active) { "Download stopped" }
                        StoreFilesPaths.finish(File(job.output), job.id)
                        val total = info.getTotalExpectedBytes()
                        update(id) { it.copy(status = StoreFilesStatus.COMPLETED, bytesDone = maxOf(total, info.getBytesDownloaded()), bytesTotal = total, message = "Game files downloaded") }
                    }
                }
            } catch (e: CancellationException) {
                synchronized(lock) { if (find(id).active) update(id) { it.copy(status = StoreFilesStatus.PAUSED, message = "Interrupted; resume to continue") } }
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Store files transfer failed")
                // Do not expose signed CDN URLs or credentials via a provider error message.
                synchronized(lock) {
                    if (find(id).active) update(id) { it.copy(status = StoreFilesStatus.FAILED, message = "Download failed. Check store sign-in, free space and folder access; retry to continue.", bytesDone = info.getBytesDownloaded(), bytesTotal = info.getTotalExpectedBytes()) }
                }
            } finally {
                info.setActive(false)
                info.removeProgressListener(listener)
                synchronized(lock) { running.remove(id); lastProgress.remove(id) }
            }
        }
        synchronized(lock) { running[id] = Running(task, info) }
        task.start()
    }

    companion object {
        fun supports(source: GameSource) = source in setOf(GameSource.GOG, GameSource.EPIC, GameSource.AMAZON, GameSource.EA, GameSource.UBISOFT)
        @Volatile private var instance: StoreFilesDownloads? = null
        fun get(context: Context): StoreFilesDownloads = instance ?: synchronized(this) {
            instance ?: StoreFilesDownloads(context.applicationContext).also { instance = it }
        }
    }
}
