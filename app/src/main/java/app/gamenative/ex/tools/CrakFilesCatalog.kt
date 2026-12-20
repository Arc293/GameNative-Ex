package app.gamenative.ex.tools

import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable data class CrakDownload(val href: String, val filename: String = "fix.zip", val badges: List<String> = emptyList())
@Serializable data class CrakGame(val name: String, val buildid: String = "", val fixes: List<CrakDownload> = emptyList())
class CrakFilesCatalog internal constructor(
    private val downloadUrl: (String) -> String = { id -> "https://pixeldrain.com/api/file/$id?download" },
) {
    private val json = Json { ignoreUnknownKeys = true }
    fun fetch(): List<CrakGame> = connection(CATALOG_URL).let { connection ->
        try { connection.inputStream.use { input -> json.decodeFromString<List<CrakGame>>(input.readBytesLimited(4 * 1024 * 1024).toString(Charsets.UTF_8)) } }
        finally { connection.disconnect() }
    }
    fun search(query: String, games: List<CrakGame>): List<CrakGame> = games.filter { it.name.contains(query.trim(), true) }.sortedBy { !it.name.equals(query.trim(), true) }
    /** Own only this fresh directory; the importer receives the actual downloaded file. */
    fun <T> withDownloadedArchive(fix: CrakDownload, cacheDirectory: File, consume: (File) -> T): T {
        val directory = java.nio.file.Files.createTempDirectory(cacheDirectory.toPath(), "crak-").toFile()
        try { return consume(download(fix, directory)) }
        finally { directory.deleteRecursively() }
    }
    fun download(fix: CrakDownload, destination: File): File {
        val uri = URI(fix.href)
        require(uri.scheme == "https" && uri.host in setOf("pixeldrain.com", "www.pixeldrain.com")) { "Open this host in the browser and import the download" }
        val id = uri.path.split('/').last().also { require(it.matches(Regex("[A-Za-z0-9]+"))) }
        check(destination.mkdirs() || destination.isDirectory)
        val output = SafePaths.resolve(destination, fix.filename)
        require(!output.exists()) { "Download already exists" }
        val connection = connection(downloadUrl(id))
        try {
            connection.inputStream.use { input ->
                output.outputStream().use { stream ->
                    val buffer = ByteArray(64 * 1024); var size = 0L
                    while (true) {
                        check(!Thread.currentThread().isInterrupted) { "Download cancelled" }
                        val count = input.read(buffer); if (count < 0) break
                        size += count; require(size <= 256L * 1024 * 1024) { "Fix archive exceeds 256 MiB" }; stream.write(buffer, 0, count)
                    }
                    require(size > 0) { "Empty download" }
                }
            }
            return output
        } catch (e: Throwable) { output.delete(); throw e } finally { connection.disconnect() }
    }
    private fun connection(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000; readTimeout = 60_000
        setRequestProperty("User-Agent", "GameNative-Ex")
        try { check(responseCode in 200..299) { "Download failed: HTTP $responseCode" } }
        catch (failure: Throwable) { disconnect(); throw failure }
    }
    private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
        while (true) { val count = read(buffer); if (count < 0) break; require(output.size() + count <= limit); output.write(buffer, 0, count) }
        return output.toByteArray()
    }
    companion object { const val CATALOG_URL = "https://raw.githubusercontent.com/KoriaPolis/CrakFiles/main/crackfiles.json" }
}
