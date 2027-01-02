package app.gamenative.ex.storefiles

import android.content.Context
import app.gamenative.PrefManager
import app.gamenative.data.DownloadInfo
import app.gamenative.data.GameSource
import app.gamenative.data.gameSource
import app.gamenative.db.dao.AmazonGameDao
import app.gamenative.db.dao.AppInfoDao
import app.gamenative.db.dao.EpicGameDao
import app.gamenative.db.dao.GOGGameDao
import app.gamenative.db.dao.StoreGameDao
import app.gamenative.service.DownloadService
import app.gamenative.service.SteamService
import app.gamenative.service.amazon.AmazonDownloadManager
import app.gamenative.service.epic.EpicDownloadManager
import app.gamenative.service.gog.GOGDownloadManager
import app.gamenative.service.store.StoreAdapters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File

internal class StoreFilesTransfer(private val context: Context) {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun gogGameDao(): GOGGameDao
        fun epicGameDao(): EpicGameDao
        fun amazonGameDao(): AmazonGameDao
        fun appInfoDao(): AppInfoDao
        fun storeGameDao(): StoreGameDao
        fun gogDownloadManager(): GOGDownloadManager
        fun epicDownloadManager(): EpicDownloadManager
        fun amazonDownloadManager(): AmazonDownloadManager
    }

    private val deps get() = EntryPointAccessors.fromApplication(context, Deps::class.java)

    /** Read paths directly from the DB, even if another store's service is not running. */
    suspend fun protectedPaths(): List<File> {
        val d = deps
        val registered = d.gogGameDao().getAllInstallPaths() +
            d.epicGameDao().getAllInstallPaths() +
            d.amazonGameDao().getAllInstallPaths() +
            d.storeGameDao().getAll().map { it.installPath } +
            d.appInfoDao().getAll().map { it.customInstallPath } +
            PrefManager.customGameManualFolders
        val roots = (DownloadService.externalVolumePaths + PrefManager.externalStoragePath)
            .filter { File(it).isAbsolute }
            .flatMap { path ->
                listOf("Steam", "GOG", "Epic", "Amazon", "EA", "UBISOFT", "CustomGames").map { File(path, it) }
            }
        return listOf(context.dataDir) + listOfNotNull(DownloadService.baseExternalAppDirPath.takeIf { File(it).isAbsolute }?.let(::File)) + roots + SteamService.allInstallPaths
            .filter { File(it).isAbsolute }.map(::File) + registered.filter { File(it).isAbsolute }.map(::File)
    }

    /** Entitlement/authentication and transfer verification remain with the actual store engines. */
    suspend fun download(job: StoreFilesJob, output: File, info: DownloadInfo) {
        val d = deps
        when (job.source) {
            GameSource.GOG -> {
                checkNotNull(d.gogGameDao().getById(job.gameId)) { "Game not found; refresh your GOG library" }
                d.gogDownloadManager().downloadGame(
                    gameId = job.gameId,
                    installPath = output,
                    downloadInfo = info,
                    language = job.language,
                    filesOnly = true,
                ).getOrThrow()
            }
            GameSource.EPIC -> {
                val game = d.epicGameDao().getById(job.gameId.toInt())
                    ?: error("Game not found; refresh your Epic library")
                d.epicDownloadManager().downloadGame(
                    context, game, output.absolutePath, info, job.language,
                    dlcIds = emptyList(), filesOnly = true,
                ).getOrThrow()
            }
            GameSource.AMAZON -> {
                val game = d.amazonGameDao().getByAppId(job.gameId.toInt())
                    ?: error("Game not found; refresh your Amazon library")
                d.amazonDownloadManager().downloadGame(context, game, output.absolutePath, info, filesOnly = true).getOrThrow()
            }
            GameSource.EA, GameSource.UBISOFT -> {
                val game = d.storeGameDao().getByAppId(job.gameId.toInt())
                    ?.takeIf { it.gameSource() == job.source } ?: error("Game not found; refresh your store library")
                val adapter = checkNotNull(StoreAdapters.of(job.source))
                check(adapter.isSignedIn(context)) { "Sign in to ${adapter.displayName} first" }
                adapter.downloadFilesOnly(context, game, output, info)
            }
            else -> error("This store does not support this download mode")
        }
    }
}
