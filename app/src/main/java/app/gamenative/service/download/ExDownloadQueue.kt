package app.gamenative.service.download

import app.gamenative.R
import app.gamenative.data.DownloadInfo
import app.gamenative.service.SteamService
import app.gamenative.utils.LocaleHelper
import kotlinx.coroutines.CoroutineScope
import timber.log.Timber
import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.service.amazon.AmazonService
import app.gamenative.service.epic.EpicService
import app.gamenative.service.gog.GOGService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

internal object ExDownloadQueue {
    // ═════════════════════════════════════════════════════════════════════════
    // Shared bounded FIFO queue across Steam/Epic/GOG/Amazon.
    // Store jobs wait for a slot before starting their transfer pipelines.
    // ═════════════════════════════════════════════════════════════════════════

    sealed interface DownloadIdentity {
        data class Store(val source: GameSource, val gameId: String): DownloadIdentity
        data class Manual(val jobId: String): DownloadIdentity
    }

    data class DownloadEntry(
        val gameSource: GameSource?,
        val gameId: String,
        val downloadInfo: DownloadInfo?,
        val dlcGameIds: List<Int>,
        val installPath: String?,
        val containerLanguage: String?,
        val dlcOnly: Boolean = false,
        val identity: DownloadIdentity = DownloadIdentity.Store(requireNotNull(gameSource),gameId),
    )

    private data class QueuedDownload(val ticket: DownloadQueueSlots.Ticket, val entry: DownloadEntry)
    private val slots = DownloadQueueSlots()
    private val registeredDownloads = linkedMapOf<String, QueuedDownload>()
    private val queueLock = Any()
    private val queueChanged = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private val startupTicket = ThreadLocal<DownloadQueueSlots.Ticket>()
    private val startingTickets = mutableSetOf<DownloadQueueSlots.Ticket>()
    private val completedDuringStartup = mutableSetOf<DownloadQueueSlots.Ticket>()
    private val retiringDownloads = java.util.IdentityHashMap<DownloadInfo, DownloadQueueSlots.Ticket>()
    private val retiringStartups = mutableSetOf<DownloadQueueSlots.Ticket>()
    private val queueScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun makeKey(gameSource: GameSource, gameId: String): String = "${gameSource.name}_$gameId"
    private fun signalQueueChanged() { queueChanged.value = queueChanged.value + 1 }

    /** Manual ownership participates in the same FIFO and never enters store dispatch. */
    internal suspend fun <T> withManualSlot(
        context: Context,
        jobId: String,
        block: suspend () -> T,
    ): T {
        val key = "MANUAL_$jobId"
        val ticket =
            synchronized(queueLock) {
                check(!registeredDownloads.containsKey(key)) { "Manual job already running" }
                slots.enqueue(key).also {
                    registeredDownloads[key] =
                        QueuedDownload(
                            it,
                            DownloadEntry(
                                null,
                                jobId,
                                null,
                                emptyList(),
                                null,
                                null,
                                identity = DownloadIdentity.Manual(jobId),
                            ),
                        )
                    signalQueueChanged()
                }
            }
        try {
            resumeNextDownload(context)
            queueChanged.first { synchronized(queueLock) { slots.isActive(ticket) } }
            return block()
        } finally {
            synchronized(queueLock) {
                if (registeredDownloads[key]?.ticket == ticket) registeredDownloads.remove(key)
                slots.remove(ticket)
                signalQueueChanged()
            }
            resumeNextDownload(context)
        }
    }

    /** Registers progress without blocking the caller or cancelling other transfers. */
    fun registerDownload(
        gameSource: GameSource,
        gameId: String,
        downloadInfo: DownloadInfo,
        dlcGameIds: List<Int> = emptyList(),
        installPath: String? = null,
        containerLanguage: String? = null,
        dlcOnly: Boolean = false,
    ) {
        val key = makeKey(gameSource, gameId)
        val accepted = synchronized(queueLock) {
            val expected = startupTicket.get()?.takeIf { it.key == key }
            val current = registeredDownloads[key]
            when {
                expected != null && current?.ticket != expected -> false
                current?.entry?.downloadInfo != null && current.entry.downloadInfo !== downloadInfo -> false
                else -> {
                    val ticket = current?.ticket ?: slots.enqueue(key)
                    registeredDownloads[key] = QueuedDownload(ticket, DownloadEntry(gameSource, gameId, downloadInfo, dlcGameIds, installPath, containerLanguage, dlcOnly))
                    if (!slots.isActive(ticket)) downloadInfo.updateStatusMessage("Queued")
                    signalQueueChanged()
                    true
                }
            }
        }
        if (!accepted) downloadInfo.cancel("Download already queued or removed")
    }

    /** Placeholder registrations are started only when a slot is claimed for them. */
    fun enqueueDownload(
        gameSource: GameSource,
        gameId: String,
        dlcGameIds: List<Int> = emptyList(),
        installPath: String? = null,
        containerLanguage: String? = null,
    ) {
        val key = makeKey(gameSource, gameId)
        synchronized(queueLock) {
            if (registeredDownloads.containsKey(key)) return
            registeredDownloads[key] = QueuedDownload(slots.enqueue(key), DownloadEntry(gameSource, gameId, null, dlcGameIds, installPath, containerLanguage))
            signalQueueChanged()
        }
    }

    /** Must be called inside the store job's try/finally, before any download work. */
    suspend fun awaitDownloadSlot(context: Context, gameSource: GameSource, gameId: String, downloadInfo: DownloadInfo) {
        val key = makeKey(gameSource, gameId)
        resumeNextDownload(context.applicationContext)
        queueChanged.first {
            synchronized(queueLock) {
                val current = registeredDownloads[key]
                if (current?.entry?.downloadInfo !== downloadInfo || !downloadInfo.isActive()) {
                    throw kotlinx.coroutines.CancellationException("Download removed or cancelled")
                }
                slots.isActive(current.ticket)
            }
        }
        if (downloadInfo.getCurrentStatusMessage() == "Queued") {
            downloadInfo.updateStatusMessage(context.getString(R.string.download_preparing))
        }
    }

    /** Release completed transfer slots before post-install save synchronization. */
    fun unregisterDownload(context: Context, gameSource: GameSource, gameId: String, downloadInfo: DownloadInfo? = null) {
        synchronized(queueLock) {
            registeredDownloads[makeKey(gameSource, gameId)]?.takeIf {
                (downloadInfo == null || it.entry.downloadInfo === downloadInfo) && it.ticket in startingTickets
            }?.let { completedDuringStartup.add(it.ticket) }
        }
        finishDownloadAttempt(context, gameSource, gameId, downloadInfo)
    }

    /** Identity-aware cleanup: an old job's finally cannot remove a newer retry. */
    fun finishDownloadAttempt(context: Context, gameSource: GameSource, gameId: String, downloadInfo: DownloadInfo?) {
        val key = makeKey(gameSource, gameId)
        val removed = synchronized(queueLock) {
            val retired = downloadInfo?.let { retiringDownloads.remove(it) }?.let { slots.remove(it) } == true
            val current = registeredDownloads[key]
            if (current == null || (downloadInfo != null && current.entry.downloadInfo !== downloadInfo)) {
                if (retired) signalQueueChanged()
                retired
            }
            else {
                registeredDownloads.remove(key)
                slots.remove(current.ticket)
                signalQueueChanged()
                true
            }
        }
        if (removed) queueScope.launch { resumeNextDownload(context.applicationContext) }
    }

    /** Cancel whichever transfer is removed, including any of several active games. */
    fun removeDownload(context: Context, gameSource: GameSource, gameId: String) {
        val key = makeKey(gameSource, gameId)
        val removed = synchronized(queueLock) {
            registeredDownloads.remove(key)?.also {
                if (slots.isActive(it.ticket)) {
                    slots.retire(it.ticket)
                    val info = it.entry.downloadInfo
                    if (info != null) retiringDownloads[info] = it.ticket else retiringStartups.add(it.ticket)
                } else slots.remove(it.ticket)
                signalQueueChanged()
            }
        }
        removed?.entry?.downloadInfo?.cancel()
        if (removed != null) queueScope.launch { resumeNextDownload(context.applicationContext) }
    }

    /** Atomic claims prevent concurrent completions from starting the same queued game twice. */
    private fun resumeNextDownload(context: Context) {
        val pendingStarts = synchronized(queueLock) {
            slots.claimAvailable(app.gamenative.PrefManager.concurrentGameDownloads).mapNotNull { ticket ->
                registeredDownloads[ticket.key]?.takeIf { it.entry.downloadInfo == null && it.entry.identity is DownloadIdentity.Store }
            }.also { entries -> startingTickets.addAll(entries.map { it.ticket }); signalQueueChanged() }
        }
        pendingStarts.forEach { queued -> queueScope.launch { startPlaceholder(context, queued) } }
    }

    private fun startPlaceholder(context: Context, queued: QueuedDownload) {
        val ticket = queued.ticket
        val entry = queued.entry
        try {
            synchronized(queueLock) { if (registeredDownloads[ticket.key]?.ticket != ticket) return }
            val localizedContext = LocaleHelper.applyLanguage(context, app.gamenative.PrefManager.appLanguage)
            // All four store entrypoints register synchronously; the thread-local generation
            // prevents a removed placeholder from registering again during its slow startup.
            startupTicket.set(ticket)
            val info = when (entry.gameSource) {
                GameSource.STEAM -> SteamService.downloadApp(entry.gameId.toInt(), SteamService.resumeModeFor(entry.gameId.toInt()))
                GameSource.AMAZON -> AmazonService.downloadGame(localizedContext, entry.gameId, requireNotNull(entry.installPath)).getOrThrow()
                GameSource.GOG -> GOGService.downloadGame(localizedContext, entry.gameId, requireNotNull(entry.installPath), requireNotNull(entry.containerLanguage)).getOrThrow()
                GameSource.EPIC -> EpicService.downloadGame(localizedContext, entry.gameId.toInt(), entry.dlcGameIds, requireNotNull(entry.installPath), requireNotNull(entry.containerLanguage), entry.dlcOnly).getOrThrow()
                GameSource.EA, GameSource.UBISOFT -> app.gamenative.service.store.StoreGames.download(context, entry.gameId.toInt()).getOrThrow()
                GameSource.CUSTOM_GAME, null -> null
            } ?: throw IllegalStateException("Store could not start the queued download")
            val stillOwned = synchronized(queueLock) {
                ticket in completedDuringStartup || registeredDownloads[ticket.key]?.let { it.ticket == ticket && it.entry.downloadInfo === info } == true
            }
            if (!stillOwned) info.cancel("Queued download was removed")
        } catch (e: Exception) {
            Timber.w(e, "Could not start queued ${entry.gameSource} download ${entry.gameId}")
            val failed = synchronized(queueLock) {
                registeredDownloads[ticket.key]?.takeIf { it.ticket == ticket }?.also {
                    registeredDownloads.remove(ticket.key)
                    slots.remove(ticket)
                    signalQueueChanged()
                }
            }
            failed?.entry?.downloadInfo?.cancel("Could not start queued download")
            queueScope.launch { resumeNextDownload(context.applicationContext) }
        } finally {
            startupTicket.remove()
            val retired = synchronized(queueLock) {
                startingTickets.remove(ticket)
                completedDuringStartup.remove(ticket)
                if (retiringStartups.remove(ticket)) {
                    slots.remove(ticket)
                    signalQueueChanged()
                    true
                } else false
            }
            if (retired) queueScope.launch { resumeNextDownload(context.applicationContext) }
        }
    }

    fun rememberedDlcSelection(gameSource: GameSource, gameId: String): Pair<List<Int>, Boolean>? =
        synchronized(queueLock) {
            registeredDownloads[makeKey(gameSource, gameId)]?.entry?.let { it.dlcGameIds to it.dlcOnly }
        }

    fun isPaused(gameSource: GameSource, gameId: String): Boolean = synchronized(queueLock) {
        registeredDownloads[makeKey(gameSource, gameId)]?.let {
            !slots.isActive(it.ticket) || it.entry.downloadInfo?.isActive() == false
        } ?: false
    }
}
