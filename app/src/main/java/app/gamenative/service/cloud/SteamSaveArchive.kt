package app.gamenative.service.cloud

import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal fun steamSavePath(prefix: String, filename: String): String {
    val path = listOf(prefix.trimEnd('/', '\\'), filename).filter { it.isNotEmpty() }
        .joinToString("/").replace('\\', '/')
    require(!prefix.startsWith('/') && !prefix.startsWith('\\'))
    require(filename.isNotEmpty() && ':' !in path && '\u0000' !in path)
    require(path.split('/').none { it.isEmpty() || it == "." || it == ".." })
    return path
}

// Steam may wrap a single cloud file in a ZIP. Only trust the manifest
// for the output name, and check the uncompressed file before accepting it.
internal fun ZipOutputStream.writeSteamSave(
    path: String,
    source: InputStream,
    compressed: Boolean,
    size: Long,
    sha: ByteArray,
) {
    val digest = MessageDigest.getInstance("SHA-1")
    val archive = if (compressed) ZipInputStream(source) else null
    (archive ?: source).use { input ->
        if (archive != null) check(archive.nextEntry?.isDirectory == false)
        putNextEntry(ZipEntry(path))
        var total = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            check(total <= size)
            digest.update(buffer, 0, count)
            write(buffer, 0, count)
        }
        check(total == size && digest.digest().contentEquals(sha))
        check(archive?.nextEntry == null)
        closeEntry()
    }
}
