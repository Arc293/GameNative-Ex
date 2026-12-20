package app.gamenative.ex.ui

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.Properties

internal data class RecentToolImport(val directory: File, val sourceName: String, val importedAt: Long)

/** Persist only app-owned extracted directories, never source URIs or archive passwords. */
internal class RecentToolImports(private val storage: File, private val staging: File) {
    private val maximum = 10

    @Synchronized fun list(): List<RecentToolImport> {
        val values = read()
        return (0 until maximum).mapNotNull { index ->
            val relative = values.getProperty("$index.path") ?: return@mapNotNull null
            val directory = resolve(relative) ?: return@mapNotNull null
            val timestamp = values.getProperty("$index.time")?.toLongOrNull() ?: return@mapNotNull null
            RecentToolImport(directory, values.getProperty("$index.name", "Imported archive").take(200), timestamp)
        }.distinctBy { it.directory.canonicalPath }.sortedByDescending { it.importedAt }
    }
    @Synchronized fun selected(): File? = read().getProperty("selected")?.let(::resolve)
    @Synchronized fun record(directory: File, sourceName: String): List<RecentToolImport> {
        val relative = relative(directory)
        val item = RecentToolImport(requireNotNull(resolve(relative)), sourceName.take(200), System.currentTimeMillis())
        val recent = (listOf(item) + list().filter { it.directory.canonicalPath != item.directory.canonicalPath }).take(maximum)
        write(recent, relative)
        return recent
    }
    @Synchronized fun select(directory: File?) {
        val selectedPath = directory?.let(::relative)
        val recent = list()
        require(selectedPath == null || recent.any { relative(it.directory) == selectedPath }) { "Import is no longer available" }
        write(recent, selectedPath)
    }
    private fun relative(directory: File): String {
        val relative = directory.absoluteFile.toPath().normalize().let { candidate ->
            val root = staging.absoluteFile.toPath().normalize()
            require(candidate.startsWith(root) && candidate != root) { "Payload must be inside tool staging" }
            root.relativize(candidate).toString()
        }
        require(resolve(relative) != null) { "Payload directory is missing or unsafe" }
        return relative
    }
    private fun resolve(relative: String): File? {
        if (relative.isBlank() || relative.startsWith('/') || relative.contains('\\') || relative.contains(':')) return null
        val parts = relative.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." }) return null
        if (!staging.isDirectory || Files.isSymbolicLink(staging.toPath())) return null
        var directory = staging
        for (part in parts) {
            directory = File(directory, part)
            if (Files.isSymbolicLink(directory.toPath())) return null
        }
        return directory.takeIf { it.isDirectory && it.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath()) }
    }
    private fun read(): Properties = Properties().also { values ->
        if (storage.isFile) {
            require(storage.length() <= 65536) { "Recent imports file is invalid" }
            storage.inputStream().use(values::load)
        }
    }
    private fun write(items: List<RecentToolImport>, selected: String?) {
        val values = Properties()
        items.take(maximum).forEachIndexed { index, item ->
            values.setProperty("$index.path", relative(item.directory))
            values.setProperty("$index.name", item.sourceName)
            values.setProperty("$index.time", item.importedAt.toString())
        }
        selected?.let { values.setProperty("selected", it) }
        check(storage.parentFile!!.mkdirs() || storage.parentFile!!.isDirectory)
        val temporary = File(storage.path + ".tmp")
        FileOutputStream(temporary).use { output -> values.store(output, "GameNative-Ex recent tool imports"); output.fd.sync() }
        check(temporary.renameTo(storage)) { "Could not save recent imports" }
    }
}
