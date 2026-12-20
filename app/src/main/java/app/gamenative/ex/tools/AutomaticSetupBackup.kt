package app.gamenative.ex.tools

import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class SetupPath(val root: String, val path: String)

@Serializable
private data class SetupFile(
    val location: SetupPath,
    val originalHash: String?,
    val appliedHash: String?,
    val blob: String? = null,
    val modified: Long = 0,
    val executable: Boolean = false,
    val permissions: String? = null,
    val originalLink: String? = null,
    val appliedLink: String? = null,
)

@Serializable
private data class SetupSnapshot(
    val version: Int = 1,
    val id: String,
    val state: String,
    val roots: Map<String, String>,
    val files: List<SetupFile>,
    val directoriesBefore: Set<SetupPath> = emptySet(),
    val createdDirectories: Set<SetupPath> = emptySet(),
)

/** Per-game automatic setup undo. The caller holds GameLocks for the entire capture/setup/finish. */
class AutomaticSetupBackup(private val storage: File) {
    private val json = Json { prettyPrint = true }
    private val manifest get() = SafePaths.resolve(storage, "snapshot.json")

    init {
        require(!Files.isSymbolicLink(storage.toPath())) { "Symbolic backup storage is not supported" }
        check(storage.mkdirs() || storage.isDirectory) { "Cannot create automatic setup backup" }
    }

    fun hasSnapshot(): Boolean = load()?.state?.let { it != "DONE" } ?: false

    fun begin(
        roots: Map<String, File>,
        selected: (rootName: String, relativePath: String) -> Boolean,
        descend: (rootName: String, relativeDirectory: String) -> Boolean = { _, _ -> true },
        selectedLink: (rootName: String, relativePath: String) -> Boolean = { _, _ -> false },
    ): Capture {
        val paths = rootPaths(roots)
        val previous = load()?.takeUnless { it.state == "DONE" }
        if (previous != null) {
            check(previous.state == "READY") { recoveryMessage }
            check(previous.roots == paths) { "Automatic setup backup belongs to different game folders" }
            validate(previous, roots)
        }
        val scan = scan(roots, selected, descend, selectedLink)
        val entries = previous?.files.orEmpty().associateBy { it.location }.toMutableMap()
        var bytes = 0L
        scan.first.forEach { location ->
            if (location !in entries) {
                val source = resolve(roots, location, allowLink = selectedLink(location.root, location.path))
                if (Files.isSymbolicLink(source.toPath())) {
                    val target = Files.readSymbolicLink(source.toPath()).toString()
                    entries[location] = SetupFile(location, linkHash(target), linkHash(target), originalLink = target, appliedLink = target)
                    return@forEach
                }
                bytes += source.length()
                check(bytes <= 32L * 1024 * 1024 * 1024) { "Automatic setup backup exceeds 32 GiB" }
                val blob = UUID.randomUUID().toString() + ".blob"
                val destination = SafePaths.resolve(storage, blob)
                durableCopy(source, destination)
                val hash = hash(destination)
                check(hash(source) == hash) { "Game file changed during automatic backup: ${location.path}" }
                entries[location] = SetupFile(location, hash, hash, blob, source.lastModified(), source.canExecute(),
                    runCatching { PosixFilePermissions.toString(Files.getPosixFilePermissions(source.toPath())) }.getOrNull())
            }
        }
        val snapshot = SetupSnapshot(id = UUID.randomUUID().toString(), state = "CAPTURING", roots = paths,
            files = entries.values.toList(), directoriesBefore = scan.second,
            createdDirectories = previous?.createdDirectories.orEmpty())
        save(snapshot) // Durable originals and intent must precede any external setup writes.
        return Capture {
            val pending = load() ?: error(recoveryMessage)
            check(pending.id == snapshot.id && pending.state == "CAPTURING") { recoveryMessage }
            check(rootPaths(roots) == paths) { "Automatic setup game folders changed during capture" }
            val after = scan(roots, selected, descend, selectedLink)
            val all = snapshot.files.associateBy { it.location }.toMutableMap()
            after.first.forEach { location ->
                if (location !in all) all[location] = SetupFile(location, null, null)
            }
            val changed = all.values.map { entry ->
                val allowLink = selectedLink(entry.location.root, entry.location.path)
                val file = resolve(roots, entry.location, allowLink)
                entry.copy(appliedHash = currentHash(file, allowLink),
                    appliedLink = if (Files.isSymbolicLink(file.toPath())) Files.readSymbolicLink(file.toPath()).toString() else null)
            }.filter { it.originalHash != it.appliedHash || it.originalLink != it.appliedLink }
            val selectedParents = after.first.flatMap { location ->
                val parts = location.path.split('/')
                (1 until parts.size).map { depth -> SetupPath(location.root, parts.take(depth).joinToString("/")) }
            }.toSet()
            val ready = snapshot.copy(state = "READY", files = changed, directoriesBefore = emptySet(),
                createdDirectories = snapshot.createdDirectories + ((after.second - snapshot.directoriesBefore) intersect selectedParents))
            validateBackups(ready)
            save(ready)
            removeUnusedBlobs(ready)
        }
    }

    class Capture internal constructor(private val complete: () -> Unit) {
        private var finished = false
        fun finish() {
            if (!finished) { complete(); finished = true }
        }
    }

    fun restore(roots: Map<String, File>) {
        val snapshot = load() ?: return
        if (snapshot.state == "DONE") return
        check(snapshot.state == "READY" || snapshot.state == "RESTORING") { recoveryMessage }
        check(snapshot.roots == rootPaths(roots)) { "Automatic setup backup belongs to different game folders" }
        // Validate all originals and all destinations before replacing even one file.
        validate(snapshot, roots)
        snapshot.createdDirectories.forEach { location ->
            val directory = resolve(roots, location)
            check(!directory.exists() || directory.isDirectory) { "Generated folder changed type: ${location.path}" }
        }
        save(snapshot.copy(state = "RESTORING"))
        snapshot.files.forEach { entry ->
            val destination = resolve(roots, entry.location, allowLink = entry.originalLink != null || entry.appliedLink != null)
            if (entry.originalLink != null) {
                val temporary = File(destination.parentFile, ".automatic-${UUID.randomUUID()}.tmp")
                check(destination.parentFile!!.mkdirs() || destination.parentFile!!.isDirectory)
                try {
                    Files.createSymbolicLink(temporary.toPath(), java.nio.file.Paths.get(entry.originalLink))
                    Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    syncDirectory(destination.parentFile)
                } finally { temporary.delete() }
            } else if (entry.originalHash != null) {
                durableCopy(SafePaths.resolve(storage, checkNotNull(entry.blob)), destination)
                check(destination.setLastModified(entry.modified)) { "Cannot restore timestamp: ${entry.location.path}" }
                if (entry.permissions != null) Files.setPosixFilePermissions(destination.toPath(), PosixFilePermissions.fromString(entry.permissions))
                else check(destination.setExecutable(entry.executable, true)) { "Cannot restore permissions: ${entry.location.path}" }
            } else {
                check((!destination.exists() && !Files.isSymbolicLink(destination.toPath())) || destination.delete()) { "Cannot remove generated file: ${entry.location.path}" }
                syncDirectory(destination.parentFile)
            }
        }
        snapshot.createdDirectories.sortedByDescending { it.path.length }.forEach { location ->
            val directory = resolve(roots, location)
            if (directory.isDirectory && directory.list()?.isEmpty() == true) {
                check(directory.delete()) { "Cannot remove generated folder: ${location.path}" }
                syncDirectory(directory.parentFile)
            }
        }
        val done = snapshot.copy(state = "DONE", files = emptyList(), createdDirectories = emptySet())
        save(done)
        removeUnusedBlobs(done)
    }

    private fun validate(snapshot: SetupSnapshot, roots: Map<String, File>) {
        validateBackups(snapshot)
        snapshot.files.forEach { entry ->
            val allowLink = entry.originalLink != null || entry.appliedLink != null
            val file = resolve(roots, entry.location, allowLink)
            val current = currentHash(file, allowLink)
            val currentLink = if (Files.isSymbolicLink(file.toPath())) Files.readSymbolicLink(file.toPath()).toString() else null
            // Reinstall/verification may already have undone some setup changes. A
            // recorded original (including absence for generated files) is safe to
            // reconcile in READY as well as RESTORING. Unknown content still fails
            // before any writes, and outstanding originals remain backed up.
            check((current == entry.appliedHash && currentLink == entry.appliedLink) ||
                (current == entry.originalHash && currentLink == entry.originalLink)) {
                "File changed since automatic setup; cannot safely restore: ${entry.location.path}"
            }
        }
    }

    private fun validateBackups(snapshot: SetupSnapshot) {
        snapshot.files.forEach { entry ->
            if (entry.originalLink != null) {
                check(entry.originalHash == linkHash(entry.originalLink)) { "Damaged automatic backup link: ${entry.location.path}" }
            } else if (entry.originalHash != null) {
                val blob = SafePaths.resolve(storage, checkNotNull(entry.blob))
                check(blob.isFile && hash(blob) == entry.originalHash) { "Missing or damaged automatic backup: ${entry.location.path}" }
            }
        }
    }

    private fun rootPaths(roots: Map<String, File>): Map<String, String> {
        require(roots.isNotEmpty()) { "No automatic setup roots" }
        val paths = roots.mapValues { (_, root) ->
            require(root.isDirectory && !Files.isSymbolicLink(root.toPath())) { "Automatic setup root must be a regular folder" }
            root.canonicalPath
        }
        val values = paths.values.map { File(it).toPath() }
        require(values.indices.none { i -> values.indices.any { j -> i != j && values[i].startsWith(values[j]) } }) { "Automatic setup roots overlap" }
        require(values.none { storage.canonicalFile.toPath().startsWith(it) || it.startsWith(storage.canonicalFile.toPath()) }) { "Backup storage overlaps game folders" }
        return paths
    }

    private fun resolve(roots: Map<String, File>, location: SetupPath, allowLink: Boolean = false): File {
        val root = roots[location.root] ?: error("Unknown backup root")
        // Validate every parent normally; an explicitly tracked final link is never followed.
        val parts = location.path.split('/')
        val directory = if (parts.size == 1) root.canonicalFile else SafePaths.resolve(root, parts.dropLast(1).joinToString("/"))
        val name = parts.last()
        require(name.isNotEmpty() && name != "." && name != ".." && name.none { it == '\\' || it == ':' || it.code < 32 }) { "Unsafe automatic setup path" }
        require(!Files.isSymbolicLink(root.toPath())) { "Symbolic automatic setup root" }
        val destination = if (allowLink) File(directory, name) else SafePaths.resolve(root, location.path)
        var parent = destination.parentFile
        while (parent != null && parent != root.canonicalFile) {
            check(!parent.exists() || parent.isDirectory) { "Automatic setup parent changed type: ${location.path}" }
            parent = parent.parentFile
        }
        return destination
    }

    private fun scan(roots: Map<String, File>, selected: (String, String) -> Boolean, descend: (String, String) -> Boolean, selectedLink: (String, String) -> Boolean): Pair<Set<SetupPath>, Set<SetupPath>> {
        val files = mutableSetOf<SetupPath>()
        val directories = mutableSetOf<SetupPath>()
        var count = 0
        roots.forEach { (name, root) ->
            fun visit(directory: File, depth: Int) {
                check(depth <= 64) { "Automatic setup folder nesting exceeds 64 levels" }
                val children = directory.listFiles() ?: error("Cannot scan automatic setup folder: $directory")
                children.forEach child@{ file ->
                    check(++count <= 250_000) { "Automatic setup scan exceeds 250000 entries" }
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    val location = SetupPath(name, relative)
                    if (Files.isSymbolicLink(file.toPath())) {
                        if (selectedLink(name, relative)) {
                            resolve(roots, location, allowLink = true)
                            files += location
                            check(files.size <= 20_000) { "Too many automatic setup files" }
                            return@child
                        }
                        if (!selected(name, relative) && !descend(name, relative)) return@child
                        error("Symbolic links are not supported in automatic setup: $relative")
                    }
                    if (file.isDirectory && !descend(name, relative)) return@child
                    if (file.isDirectory) { directories += location; visit(file, depth + 1) }
                    else if (selected(name, relative) || selectedLink(name, relative)) {
                        require(file.isFile) { "Automatic setup target is not a regular file: $relative" }
                        SafePaths.resolve(root, relative)
                        files += location
                        check(files.size <= 20_000) { "Too many automatic setup files" }
                    }
                }
            }
            visit(root, 0)
        }
        return files to directories
    }

    private fun load(): SetupSnapshot? {
        if (!manifest.exists()) return null
        check(manifest.isFile && manifest.length() <= 32 * 1024 * 1024) { "Invalid automatic setup manifest" }
        val snapshot = json.decodeFromString<SetupSnapshot>(manifest.readText())
        check(snapshot.version == 1 && snapshot.state in setOf("CAPTURING", "READY", "RESTORING", "DONE")) { "Invalid automatic setup manifest" }
        check(snapshot.files.size <= 20_000 && snapshot.files.map { it.location }.distinct().size == snapshot.files.size) { "Invalid automatic setup entries" }
        snapshot.files.forEach { entry ->
            check((entry.originalHash == null) == (entry.blob == null && entry.originalLink == null))
            check(entry.originalLink == null || entry.blob == null)
            check(entry.appliedLink == null || entry.appliedHash == linkHash(entry.appliedLink)) { "Invalid automatic setup original" }
            check(entry.originalHash == null || entry.originalHash.matches(Regex("[a-f0-9]{64}")))
            check(entry.appliedHash == null || entry.appliedHash.matches(Regex("[a-f0-9]{64}")))
            check(entry.blob == null || entry.blob.matches(Regex("[a-f0-9-]{36}\\.blob")))
            check(entry.location.root in snapshot.roots) { "Unknown automatic setup root" }
        }
        return snapshot
    }

    private fun save(snapshot: SetupSnapshot) = FixJournal.durableWrite(manifest, json.encodeToString(snapshot).toByteArray())

    private fun removeUnusedBlobs(snapshot: SetupSnapshot) {
        val used = snapshot.files.mapNotNull { it.blob }.toSet()
        storage.listFiles()?.filter { it.name.matches(Regex("[a-f0-9-]{36}\\.blob")) && it.name !in used }
            ?.forEach { if (!Files.isSymbolicLink(it.toPath())) it.delete() }
        syncDirectory(storage)
    }

    private fun linkHash(target: String): String = FixJournal.hash(("symlink\u0000" + target).toByteArray())

    private fun currentHash(file: File, allowLink: Boolean = false): String? {
        if (Files.isSymbolicLink(file.toPath())) {
            check(allowLink) { "Unexpected symbolic automatic setup target" }
            return linkHash(Files.readSymbolicLink(file.toPath()).toString())
        }
        check(!file.exists() || file.isFile) { "Automatic setup file changed type: ${file.name}" }
        return if (file.isFile) hash(file) else null
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val size = input.read(buffer); if (size < 0) break; digest.update(buffer, 0, size) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun durableCopy(source: File, destination: File) {
        val missing = mutableListOf<File>()
        var parent = destination.parentFile
        while (parent != null && !parent.exists()) { missing += parent; parent = parent.parentFile }
        check(destination.parentFile!!.mkdirs() || destination.parentFile!!.isDirectory)
        missing.asReversed().forEach { syncDirectory(it.parentFile); syncDirectory(it) }
        val temporary = File(destination.parentFile, ".automatic-${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temporary).use { output -> source.inputStream().use { it.copyTo(output) }; output.fd.sync() }
            Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            syncDirectory(destination.parentFile)
        } finally { temporary.delete() }
    }

    private fun syncDirectory(directory: File?) {
        if (directory != null) runCatching { FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }

    private val recoveryMessage = "Automatic setup was interrupted; its backup needs recovery before setup or mode changes can continue"
}
