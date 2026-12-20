package app.gamenative.ex.hubcap

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/** Reads into bounded memory; archive-controlled names are never used as filesystem destinations. */
internal object HubcapArchive {
    const val MAX_DOWNLOAD_BYTES = 64 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 128 * 1024 * 1024

    fun read(bytes: ByteArray, maxEntryBytes: Int = 32 * 1024 * 1024, maxEntries: Int = 2048): Map<String, ByteArray> {
        if (bytes.size > MAX_DOWNLOAD_BYTES) throw HubcapException("Hubcap archive is too large")
        if (bytes.size < 4 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4b.toByte()) {
            throw HubcapException("Hubcap returned an invalid archive, possibly an HTML error page")
        }
        val files = linkedMapOf<String, ByteArray>()
        val seen = mutableSetOf<String>()
        var total = 0L
        var count = 0
        try {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++count > maxEntries) throw HubcapException("Hubcap archive contains too many files")
                    val name = entry.name
                    val segments = name.trimEnd('/').split('/')
                    if (name.isBlank() || name.length > 512 || name.startsWith('/') || name.any { it == '\\' || it == ':' || it.code < 32 } ||
                        segments.any { it.isEmpty() || it == "." || it == ".." } || !seen.add(name.lowercase())
                    ) throw HubcapException("Hubcap archive contains an unsafe or duplicate path")
                    if (entry.isDirectory) { zip.closeEntry(); continue }
                    if (entry.size > maxEntryBytes) throw HubcapException("Hubcap archive entry is too large")
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        total += read
                        if (output.size().toLong() + read > maxEntryBytes || total > MAX_TOTAL_BYTES) throw HubcapException("Hubcap archive exceeds extraction limits")
                        output.write(buffer, 0, read)
                    }
                    files[name] = output.toByteArray()
                    zip.closeEntry()
                }
            }
        } catch (e: HubcapException) {
            throw e
        } catch (e: Exception) {
            throw HubcapException("Hubcap archive is damaged", e)
        }
        if (files.isEmpty()) throw HubcapException("Hubcap archive is empty")
        return files
    }
}
