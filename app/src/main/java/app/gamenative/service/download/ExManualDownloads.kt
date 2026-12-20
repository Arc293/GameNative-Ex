package app.gamenative.service.download

import app.gamenative.data.SteamApp
import app.gamenative.service.SteamService
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import app.gamenative.service.download.GameDownloadService.resolveCdnServers
import app.gamenative.service.download.GameDownloadService.serversToJson
import app.gamenative.service.download.GameDownloadService.toHex
import app.gamenative.service.download.GameDownloadService.CDN_AUTH_TOKEN_TIMEOUT_MS
import app.gamenative.service.download.GameDownloadService.DownloadFailedException
import app.gamenative.service.download.GameDownloadService.SHOW_PIPELINE_LOGS

internal class ExManualDownloads(
    private val fetchAppInfoLive: suspend (SteamApps, Int) -> SteamApp?,
    private val fetchManifestRequestCode: suspend (SteamContent, Int, Int, Long, String, kotlinx.coroutines.CoroutineScope) -> Long,
) {
    /** Manual downloads use PICS directly and never decorate or register an app. */
    internal suspend fun cleanAppInfo(appId: Int): SteamApp? {
        require(appId > 0)
        if (!SteamService.isLoggedIn) return null
        val apps =
            SteamService.instance?.steamClient?.getHandler(SteamApps::class.java) ?: return null
        return fetchAppInfoLive(apps, appId)
    }

    internal suspend fun validateCleanAccess(
        appId: Int,
        depot: app.gamenative.ex.clean.CleanDepot,
    ) {
        cleanDepotKey(appId, depot)
    }

    private suspend fun cleanDepotKey(
        appId: Int,
        depot: app.gamenative.ex.clean.CleanDepot,
    ): ByteArray {
        depot.suppliedKey()?.let { key ->
            require(key.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid supplied depot key" }
            return key.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }
        check(SteamService.isLoggedIn) { "Sign in to Steam first" }
        val apps =
            SteamService.instance?.steamClient?.getHandler(SteamApps::class.java)
                ?: error("Steam client unavailable")
        val owner = depot.owningAppId.takeIf { it > 0 } ?: appId
        var result = apps.getDepotDecryptionKey(depot.depotId, owner).await()
        if (result.result != EResult.OK && owner != appId)
            result = apps.getDepotDecryptionKey(depot.depotId, appId).await()
        check(result.result == EResult.OK && result.depotKey.size == 32) {
            "Steam denied access to depot ${depot.depotId}"
        }
        return result.depotKey
    }

    /** One immutable manual depot, without library/fix/installed-state callbacks. */
    internal suspend fun downloadCleanDepot(
        appId: Int,
        branch: String,
        depot: app.gamenative.ex.clean.CleanDepot,
        output: String,
        onProgress: (Long, Long) -> Unit,
    ) = coroutineScope {
        check(SteamService.isLoggedIn) { "Sign in to Steam before downloading" }
        val content =
            SteamService.instance?.steamClient?.getHandler(SteamContent::class.java)
                ?: error("Connect to Steam for CDN access")
        val servers = resolveCdnServers(content, this)
        check(servers.isNotEmpty()) { "No Steam CDN servers available" }
        val key = cleanDepotKey(appId, depot)
        val gid = depot.manifestId.toULong().toLong()
        val owner = depot.owningAppId.takeIf { it > 0 } ?: appId
        val code =
            if (depot.suppliedManifestPath != null) 0
            else fetchManifestRequestCode(content, depot.depotId, owner, gid, branch, this)
        val config = app.gamenative.utils.DownloadSpeedConfig()
        val plan =
            JSONObject()
                .put("install_dir", output)
                .put("filename_policy", "exact")
                .put("fresh", true)
                .put("ca_bundle_path", "")
                .put("max_workers", config.maxDownloads)
                .put("process_workers", config.maxDecompress)
                .put("pipeline_logs", SHOW_PIPELINE_LOGS)
                .put("servers", serversToJson(servers))
                .put(
                    "depots",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("depot_id", depot.depotId)
                                .put("manifest_id", depot.manifestId)
                                .put("depot_key_hex", key.toHex())
                                .put("manifest_request_code", code.toULong().toString())
                                .put("supplied_manifest_path", depot.suppliedManifestPath)
                        ),
                )
                .toString()
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        var handle = 0L
        val listener =
            object : NativeSteamDownloadListener {
                override fun onProgress(
                    depotId: Int,
                    depotDone: Long,
                    depotTotal: Long,
                    depotsDone: Int,
                    depotsTotal: Int,
                    verifying: Boolean,
                ) {
                    onProgress(depotDone, depotTotal)
                }

                override fun refreshManifestRequestCode(depotId: Int, manifestId: Long): Long =
                    runCatching {
                            kotlinx.coroutines.runBlocking {
                                fetchManifestRequestCode(
                                    content,
                                    depotId,
                                    owner,
                                    manifestId,
                                    branch,
                                    this,
                                )
                            }
                        }
                        .getOrDefault(0L)

                override fun getCdnAuthToken(depotId: Int, host: String): String? =
                    runCatching {
                            kotlinx.coroutines.runBlocking {
                                kotlinx.coroutines.withTimeoutOrNull(CDN_AUTH_TOKEN_TIMEOUT_MS) {
                                    content
                                        .getCDNAuthToken(
                                            app = owner,
                                            depot = depotId,
                                            hostName = host,
                                            parentScope = this,
                                        )
                                        .await()
                                        .takeIf { it.result == EResult.OK }
                                        ?.token
                                }
                            }
                        }
                        .getOrNull()

                override fun onComplete(
                    success: Boolean,
                    error: String,
                    bytesWritten: Long,
                    depotsCompleted: Int,
                    depotsSkipped: Int,
                ) {
                    if (success && depotsCompleted == 1 && depotsSkipped == 0) done.complete(Unit)
                    else
                        done.completeExceptionally(
                            DownloadFailedException(
                                app.gamenative.ex.clean.CleanFailure.reason(error)
                            )
                        )
                }
            }
        NativeRunLifetime.run(
            done,
            { if (handle != 0L) NativeSteamDownload.cancel(handle) },
            { if (handle != 0L) NativeSteamDownload.release(handle) },
        ) {
            handle = NativeSteamDownload.start(plan, listener)
            check(handle != 0L) { "Native Steam downloader failed to start" }
        }
    }
}
