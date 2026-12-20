package app.gamenative.ex.clean

import android.content.Context
import app.gamenative.data.DepotInfo
import app.gamenative.service.SteamService
import app.gamenative.service.download.GameDownloadService
import app.gamenative.ex.hubcap.HubcapRepository
import `in`.dragonbra.javasteam.types.DepotManifest
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

internal class CleanProvider(context: Context) {
    private val hubcap = HubcapRepository.get(context)

    suspend fun search(source: CleanSource, query: String): List<CleanGame> {
        require(query.isNotBlank()) { "Enter a game name or app ID" }
        if (source == CleanSource.HUBCAP)
            return hubcap.search(query).map { CleanGame(it.appId, it.name) }
        require(SteamService.isLoggedIn) { "Sign in to Steam first" }
        query.trim().toIntOrNull()?.let { id ->
            return listOfNotNull(
                GameDownloadService.manual.cleanAppInfo(id)?.let {
                    CleanGame(it.id, it.name.ifBlank { "App $id" })
                }
            )
        }
        return SteamService.instance!!
            .appDao
            .getAllOwnedApps()
            .first()
            .filter { it.name.contains(query.trim(), true) }
            .map { CleanGame(it.id, it.name) }
            .take(100)
    }

    suspend fun discover(
        source: CleanSource,
        game: CleanGame,
        branch: String,
        refresh: Boolean,
    ): CleanDiscovery {
        if (source == CleanSource.HUBCAP) {
            require(branch == "public") { "Hubcap supplies the current public manifests" }
            val bundle = hubcap.fetchBundle(game.appId, game.name, refresh)
            val metadata =
                try {
                    GameDownloadService.manual.cleanAppInfo(game.appId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            val depots =
                bundle.depots.map { supplied ->
                    val info = metadata?.depots?.get(supplied.depotId)
                    CleanDepotMetadata.map(
                            game.appId,
                            supplied.depotId,
                            info,
                            supplied.manifestId,
                            DepotManifest.deserialize(File(supplied.manifestPath).readBytes())
                                .files
                                .sumOf { it.totalSize },
                        )
                        .copy(
                            suppliedManifestPath = supplied.manifestPath,
                            keyHex = supplied.depotKeyHex,
                        )
                }
            return CleanDiscovery(game, source, "public", listOf("public"), depots)
        }
        require(SteamService.isLoggedIn) { "Sign in to Steam first" }
        val app =
            GameDownloadService.manual.cleanAppInfo(game.appId) ?: error("Steam metadata is unavailable")
        val branches =
            (listOf("public") + app.branches.filterValues { !it.pwdRequired }.keys).distinct()
        require(branch in branches) { "Branch is unavailable or requires a password" }
        val depots =
            app.depots.map { (id, info) ->
                val owner =
                    info.depotFromApp.takeIf { it > 0 }
                        ?: info.dlcAppId.takeIf { it > 0 }
                        ?: game.appId
                val actual =
                    if (info.manifests[branch] == null && info.depotFromApp > 0)
                        GameDownloadService.manual.cleanAppInfo(owner)?.depots?.get(id) ?: info
                    else info
                val manifest = actual.manifests[branch]
                val depot =
                    CleanDepotMetadata.map(
                            game.appId,
                            id,
                            actual,
                            manifest?.gid?.toULong()?.toString() ?: "0",
                            manifest?.size,
                        )
                        .copy(owningAppId = owner)
                val unavailable =
                    if (manifest == null || manifest.gid == 0L)
                        "No current manifest for branch $branch"
                    else
                        try {
                            GameDownloadService.manual.validateCleanAccess(game.appId, depot)
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            "Steam denied depot access or CDN is unavailable"
                        }
                depot.copy(unavailableReason = unavailable)
            }
        return CleanDiscovery(
            CleanGame(game.appId, app.name.ifBlank { game.name }),
            source,
            branch,
            branches,
            depots,
        )
    }
}

internal object CleanDepotMetadata {
    fun map(appId: Int, id: Int, info: DepotInfo?, gid: String, bytes: Long?) =
        CleanDepot(
            id,
            "Depot $id",
            gid,
            info
                ?.osList
                ?.filter { it.name != "none" }
                ?.joinToString(", ") { it.name }
                ?.ifBlank { "Unknown" } ?: "Unknown",
            info?.osArch?.keyValName?.takeUnless { it == "unknown" } ?: "Unknown",
            info?.language?.ifBlank { "Unknown" } ?: "Unknown",
            bytes,
            owningAppId =
                info?.depotFromApp?.takeIf { it > 0 } ?: info?.dlcAppId?.takeIf { it > 0 } ?: appId,
        )
}
