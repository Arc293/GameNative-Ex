package app.gamenative.service.cloud

import android.content.ContentResolver
import android.net.Uri
import app.gamenative.service.SteamService
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import okhttp3.Request

// Read-only snapshot. No Wine prefix, UFS configuration or sync checkpoints required.
internal suspend fun exportSteamCloud(
    resolver: ContentResolver,
    destination: Uri,
    appId: Int,
): Int = withContext(Dispatchers.IO) {
    var completed = false
    try {
        val service = checkNotNull(SteamService.instance)
        val cloud = checkNotNull(service.steamCloudHandler())
        val client = checkNotNull(service.steamClient).configuration.httpClient
        val account = checkNotNull(SteamService.userSteamId)
        val manifest = cloud.getAppFileListChange(appId, 0L).await()
        val files = manifest.files.filter { it.persistState.number == 0 }
        if (files.isEmpty()) return@withContext 0

        ZipOutputStream(checkNotNull(resolver.openOutputStream(destination)).buffered()).use { zip ->
            for (file in files) {
                currentCoroutineContext().ensureActive()
                check(SteamService.userSteamId == account)
                val prefix = if (file.hasPathPrefixIndex) manifest.pathPrefixes[file.pathPrefixIndex] else ""
                val path = steamSavePath(prefix, file.filename)
                val info = cloud.clientFileDownload(appId, path).await()
                check(info.urlHost.isNotEmpty())
                val scheme = if (info.useHttps) "https" else "http"
                val request = Request.Builder()
                    .url("$scheme://${info.urlHost}/${info.urlPath.trimStart('/')}")
                info.requestHeaders.forEach { request.addHeader(it.name, it.value) }
                client.newCall(request.build()).execute().use { response ->
                    check(response.isSuccessful)
                    zip.writeSteamSave(
                        path, checkNotNull(response.body).byteStream(),
                        info.fileSize != info.rawFileSize, file.rawFileSize.toLong(), file.shaFile,
                    )
                }
            }
        }
        completed = true
        files.size
    } finally {
        // CreateDocument gives us a new document. Discard empty or partial exports.
        if (!completed) runCatching { resolver.delete(destination, null, null) }
    }
}
