package app.gamenative.ex.clean

import java.io.File
import java.nio.file.Files

object CleanPaths {
    fun outputPath(destination: String, game: CleanGame, depot: CleanDepot): String {
        require(game.appId > 0 && depot.depotId > 0 && depot.manifestId.toULongOrNull() != null)
        val safe =
            game.name
                .map { if (it.code < 32 || it in "/\\:*?\"<>|") '_' else it }
                .joinToString("")
                .trim()
                .trim('.')
                .take(120)
                .ifBlank { "Game" }
        return File(destination, "${safe}_${game.appId}/depot_${depot.depotId}/${depot.manifestId}")
            .absolutePath
    }

    internal fun noSymlinks(file: File) {
        var current: File? = file.absoluteFile
        while (current != null) {
            require(!Files.isSymbolicLink(current.toPath())) { "Destination has a symbolic link" }
            current = current.parentFile
        }
    }

    internal fun destination(path: String): File {
        val root = File(path)
        require(root.isAbsolute && root.isDirectory) {
            "Destination is unavailable; select a mounted directory"
        }
        noSymlinks(root)
        require(root.canWrite()) { "Destination is not writable" }
        val probe = File.createTempFile(".clean-write-", ".tmp", root)
        require(probe.delete()) { "Destination write check failed" }
        return root
    }

    internal fun claim(directory: File, id: String, allowCreate: Boolean = true) {
        noSymlinks(directory)
        val owner = File(directory, ".steamidra-clean-owner")
        require(!Files.isSymbolicLink(owner.toPath())) {
            "Destination ownership marker is a symbolic link"
        }
        if (directory.exists())
            require(directory.isDirectory && owner.isFile && owner.readText() == id) {
                "Destination contains files owned by another job"
            }
        else {
            require(allowCreate) { "Original depot directory or destination volume is unavailable" }
            require(directory.mkdirs()) { "Cannot create depot destination" }
            owner.writeText(id)
        }
        require(directory.canWrite()) { "Depot destination is not writable" }
    }

    internal fun requireOutside(paths: List<File>, protected: List<File>) {
        require(
            paths.none { candidate ->
                protected.any {
                    candidate.canonicalFile.toPath().startsWith(it.canonicalFile.toPath())
                }
            }
        ) {
            "Choose a destination outside installed games and private tools"
        }
    }

    /**
     * Preflight all leaves, then roll back only newly created, empty claims if publication fails.
     */
    internal fun <T> withClaims(directories: List<File>, id: String, publish: () -> T): T {
        directories.forEach { directory ->
            noSymlinks(directory)
            if (directory.exists()) claim(directory, id, allowCreate = false)
        }
        val created = mutableListOf<File>()
        val markers = mutableListOf<File>()
        try {
            directories.forEach { directory ->
                if (directory.exists()) claim(directory, id, allowCreate = false)
                else {
                    val missing =
                        generateSequence(directory.absoluteFile) { it.parentFile }
                            .takeWhile { !it.exists() }
                            .toList()
                            .asReversed()
                    missing.forEach {
                        require(it.mkdir()) { "Could not create depot destination" }
                        created += it
                    }
                    val marker = File(directory, ".steamidra-clean-owner")
                    require(marker.createNewFile()) { "Destination ownership conflict" }
                    markers += marker
                    marker.outputStream().use { stream ->
                        stream.write(id.toByteArray())
                        stream.fd.sync()
                    }
                }
            }
            return publish()
        } catch (e: Exception) {
            markers.asReversed().forEach { marker ->
                if (
                    !Files.isSymbolicLink(marker.toPath()) &&
                        marker.isFile &&
                        (marker.length() == 0L ||
                            runCatching { marker.readText() == id }.getOrDefault(false))
                )
                    marker.delete()
            }
            created.asReversed().forEach {
                it.delete()
            } // File.delete only removes empty directories.
            throw e
        }
    }
}
