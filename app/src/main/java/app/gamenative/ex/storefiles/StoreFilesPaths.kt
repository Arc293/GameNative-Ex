package app.gamenative.ex.storefiles

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

/** A standalone export owns a new child directory, never a user's existing folder. */
internal object StoreFilesPaths {
    private const val OWNER = ".gamenative-ex-files-owner"

    fun output(root: File, title: String, source: String, gameId: String): File {
        require(source.matches(Regex("[A-Z]+")) && gameId.matches(Regex("-?[0-9]+")))
        var safe = title.map { if (it.code < 32 || it in "/\\:*?\"<>|") '_' else it }
            .joinToString("").trim().trim('.').take(100).trimEnd(' ', '.').ifBlank { "Game" }
        // Keep the generated name below common FAT/exFAT and ext4 component limits.
        while (safe.toByteArray(Charsets.UTF_8).size > 180) {
            safe = safe.dropLast(1)
        }
        return File(root, "$safe [$source-$gameId]")
    }

    fun validate(root: File, output: File, protected: List<File>) {
        require(root.isAbsolute && root.isDirectory && root.canWrite()) { "Choose a writable, mounted local folder" }
        noSymlinkAncestors(root)
        noSymlinkAncestors(output)
        require(output.canonicalFile.parentFile == root.canonicalFile) { "Invalid game output path" }
        val target = output.canonicalFile.toPath()
        require(protected.none {
            val path = it.canonicalFile.toPath()
            target.startsWith(path) || path.startsWith(target)
        }) { "Choose a folder outside existing games and GameNative's managed storage" }
        val probe = File.createTempFile(".gamenative-write-", ".tmp", root)
        check(probe.delete()) { "Destination write check failed" }
    }

    fun claimNew(output: File, id: String) {
        noSymlinkAncestors(output)
        // Atomic creation, including rejection of an existing but empty directory.
        Files.createDirectory(output.toPath())
        try {
            Files.write(File(output, OWNER).toPath(), id.toByteArray(), StandardOpenOption.CREATE_NEW)
        } catch (e: Exception) {
            output.delete() // only deletes an empty directory created by this call
            throw e
        }
    }

    fun verifyClaim(output: File, id: String) {
        noSymlinkAncestors(output)
        val owner = File(output, OWNER).toPath()
        require(output.isDirectory && Files.isRegularFile(owner, LinkOption.NOFOLLOW_LINKS) &&
            owner.toFile().readText() == id) { "Original download folder is missing or belongs to another job" }
        // Do not let resumed exports follow a symlink added after a previous run.
        Files.walk(output.toPath()).use { paths ->
            require(paths.noneMatch { Files.isSymbolicLink(it) }) { "Download folder contains a symbolic link" }
        }
        require(output.canWrite()) { "Download folder is not writable" }
    }

    fun finish(output: File, id: String) {
        noSymlinkAncestors(output)
        val owner = File(output, OWNER)
        check(Files.isRegularFile(owner.toPath(), LinkOption.NOFOLLOW_LINKS) && owner.readText() == id)
        check(owner.delete()) { "Could not remove download ownership marker" }
    }

    private fun noSymlinkAncestors(file: File) {
        generateSequence(file.absoluteFile) { it.parentFile }.forEach {
            require(!Files.isSymbolicLink(it.toPath())) { "Destination contains a symbolic link" }
        }
    }
}
