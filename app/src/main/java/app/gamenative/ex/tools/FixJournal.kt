package app.gamenative.ex.tools

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.channels.FileChannel
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Every downloader, launch and tool operation uses the Steam app id as its key. */
interface GameMutationLock {
    fun tryAcquire(gameId: String): Closeable?
    fun isLocked(gameId: String): Boolean
    fun <T> withLock(gameId: String, action: () -> T): T
    suspend fun <T> withSuspendingLock(gameId: String, action: suspend () -> T): T
}
object GameLocks : GameMutationLock {
    private val locks = ConcurrentHashMap<String, Semaphore>()
    override fun tryAcquire(gameId: String): Closeable? {
        val semaphore = locks.computeIfAbsent(gameId) { Semaphore(1, true) }
        if (!semaphore.tryAcquire()) return null
        val closed = AtomicBoolean(false)
        return Closeable { if (closed.compareAndSet(false, true)) semaphore.release() }
    }
    override fun isLocked(gameId: String) = locks[gameId]?.availablePermits() == 0
    override fun <T> withLock(gameId: String, action: () -> T): T {
        val lease = tryAcquire(gameId) ?: error("Game is busy: $gameId")
        return lease.use { action() }
    }
    override suspend fun <T> withSuspendingLock(gameId: String, action: suspend () -> T): T {
        var lease = tryAcquire(gameId)
        while (lease == null) { delay(50); lease = tryAcquire(gameId) }
        return lease.use { action() }
    }
}

data class FixTarget(val gameId: String, val root: File)
data class FixRequest(val target: FixTarget, val payloadDirectory: File? = null, val options: Map<String, String> = emptyMap())
data class FixPreview(val providerId: String, val paths: List<String>, val conflicts: List<String> = emptyList(), val warnings: List<String> = emptyList(), val browserUrl: String? = null)
data class FixReceipt(val operationId: String, val providerId: String, val paths: List<String>)
interface FixProvider {
    val id: String
    val displayName: String
    fun preview(request: FixRequest): FixPreview
    fun apply(request: FixRequest): FixReceipt
    fun rollback(target: FixTarget, operationId: String)
}

object SafePaths {
    fun resolve(root: File, relative: String): File {
        require(relative.isNotBlank() && !relative.contains('\\') && !relative.contains(':') && !relative.startsWith('/')) { "Unsafe path: $relative" }
        val parts = relative.split('/')
        require(parts.all { it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c.code < 32 } }) { "Unsafe path: $relative" }
        require(!Files.isSymbolicLink(root.toPath())) { "Symbolic game roots are not supported" }
        val base = root.canonicalFile
        var path = base
        parts.forEach { part ->
            path = File(path, part)
            require(!Files.isSymbolicLink(path.toPath())) { "Symbolic links are not allowed: $relative" }
        }
        require(path.canonicalFile.toPath().startsWith(base.toPath())) { "Path leaves selected folder" }
        return path
    }
    fun files(root: File): List<File> {
        require(root.isDirectory && !Files.isSymbolicLink(root.toPath())) { "Select a regular folder" }
        val result = mutableListOf<File>()
        fun visit(dir: File) {
            dir.listFiles()?.sortedBy { it.name }?.forEach { file ->
                require(!Files.isSymbolicLink(file.toPath())) { "Symbolic links are not supported: ${file.name}" }
                if (file.isDirectory) visit(file) else if (file.isFile) result += file
            } ?: error("Cannot read folder: ${dir.name}")
        }
        visit(root)
        return result
    }
}

@Serializable data class JournalEntry(val path: String, val existed: Boolean, val originalHash: String?, val appliedHash: String?, val modified: Long, val executable: Boolean, val permissions: String? = null)
@Serializable data class ToolOperation(val operationId: String, val gameId: String, val rootPath: String, val providerId: String, val timestamp: Long, val state: String, val entries: List<JournalEntry>, val createdDirectories: List<String> = emptyList(), val note: String = "", val preserveNewerOnRollback: Boolean = false, val preservedPaths: List<String> = emptyList())

/** Backup and manifest are fsynced BEFORE the first game-file mutation. Interrupted work stays recoverable. */
class FixJournal(private val storage: File, private val locks: GameMutationLock = GameLocks,
    private val beforeApply: (FixTarget, String) -> Unit = { _, _ -> },
    private val beforeRollback: (FixTarget) -> Unit = {},
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    init { require(storage.mkdirs() || storage.isDirectory) }
    fun history(gameId: String? = null): List<ToolOperation> = storage.listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { dir ->
        File(dir, "operation.json").takeIf { it.isFile }?.let { json.decodeFromString<ToolOperation>(it.readText()) }
    }.filter { gameId == null || it.gameId == gameId }.sortedByDescending { it.timestamp }
    fun conflicts(target: FixTarget, provider: String, paths: Collection<String>): List<String> {
        val requested = paths.map { it.lowercase() }.toSet()
        return history(target.gameId).filter { it.rootPath == target.root.canonicalPath && it.state in setOf("APPLIED", "PREPARED", "STALE", "RECOVERY_REQUIRED", "ROLLING_BACK") }
            .flatMap { op ->
                val emulatorModes = setOf("goldberg", "coldclient", "coldloader")
                if (provider in emulatorModes && op.providerId in emulatorModes && provider != op.providerId) {
                    listOf("${op.providerId} must be rolled back before switching emulator mode (${op.operationId})")
                } else op.entries.filter { it.path.lowercase() in requested }.map { "${it.path}: ${op.providerId} (${op.operationId})" }
            }
    }
    fun modifiedPaths(gameId: String): Set<String> = history(gameId)
        .filter { it.providerId != "save-restore" && it.state in setOf("APPLIED", "STALE", "ROLLING_BACK") }
        .flatMap { it.entries.map { entry -> entry.path } }.toSet()
    /** Failed updates can leave a stale tool fully intact; launch it only while its files still match. */
    fun runtimeOperations(target: FixTarget): List<ToolOperation> = history(target.gameId).filter { operation ->
        operation.providerId != "save-restore" && operation.rootPath == target.root.canonicalPath &&
            operation.state in setOf("APPLIED", "STALE") && operation.entries.all { entry ->
                runCatching {
                    val file = SafePaths.resolve(target.root, entry.path)
                    (!file.exists() || file.isFile) && (if (file.isFile) hashFile(file) else null) == entry.appliedHash
                }.getOrDefault(false)
            }
    }
    /** Call while holding the download lease, before updated depots replace files. */
    fun markUpdatesStale(gameId: String) {
        history(gameId).filter { it.providerId != "save-restore" && it.state == "APPLIED" }
            .forEach { save(it.copy(state = "STALE", note = "Game files updated; check hashes before rollback")) }
    }
    fun apply(target: FixTarget, provider: String, files: Map<String, ByteArray?>): FixReceipt = applyComputed(target, provider) { files }
    fun applyComputed(target: FixTarget, provider: String, changes: () -> Map<String, ByteArray?>): FixReceipt = locks.withLock(target.gameId) {
        beforeApply(target, provider)
        val files = changes()
        require(target.root.isDirectory) { "Game folder does not exist" }
        require(files.isNotEmpty()) { "No files selected" }
        require(files.keys.map { it.lowercase() }.distinct().size == files.size) { "Duplicate Windows paths" }
        files.keys.forEach { path -> val dest = SafePaths.resolve(target.root, path); require(!dest.exists() || dest.isFile) { "Destination is not a file: $path" } }
        val conflicts = conflicts(target, provider, files.keys)
        check(conflicts.isEmpty()) { "Rollback conflicting tools first: ${conflicts.joinToString()}" }
        val id = UUID.randomUUID().toString()
        val dir = File(storage, id); check(dir.mkdirs()); syncDirectory(storage)
        val createdDirs = mutableSetOf<String>()
        val entries = files.map { (path, bytes) ->
            val dest = SafePaths.resolve(target.root, path)
            var parent = dest.parentFile
            while (parent != null && parent != target.root.canonicalFile && !parent.exists()) {
                createdDirs += parent.relativeTo(target.root.canonicalFile).invariantSeparatorsPath; parent = parent.parentFile
            }
            if (dest.exists()) durableWrite(SafePaths.resolve(File(dir, "backup"), path), dest.readBytes())
            JournalEntry(path, dest.exists(), if (dest.exists()) hash(dest.readBytes()) else null, bytes?.let(::hash), dest.lastModified(), dest.canExecute(), if (dest.exists()) permissions(dest) else null)
        }
        var operation = ToolOperation(id, target.gameId, target.root.canonicalPath, provider, System.currentTimeMillis(), "PREPARED", entries, createdDirs.toList())
        save(operation)
        try {
            files.forEach { (path, bytes) ->
                val dest = SafePaths.resolve(target.root, path)
                if (bytes == null) { check(!dest.exists() || dest.delete()); syncDirectory(dest.parentFile) } else durableWrite(dest, bytes)
            }
            operation = operation.copy(state = "APPLIED"); save(operation)
        } catch (failure: Throwable) {
            try { restore(target, operation, enforceAppliedHash = false); save(operation.copy(state = "ROLLED_BACK", note = "Apply failed; original files restored")) }
            catch (restoreFailure: Throwable) { save(operation.copy(state = "RECOVERY_REQUIRED")); failure.addSuppressed(restoreFailure) }
            throw failure
        }
        FixReceipt(id, provider, files.keys.toList())
    }
    fun rollback(target: FixTarget, operationId: String) = locks.withLock(target.gameId) {
        beforeRollback(target)
        val operation = history(target.gameId).firstOrNull { it.operationId == operationId } ?: error("Operation not found")
        check(operation.rootPath == target.root.canonicalPath) { "Backup belongs to a different game folder" }
        check(operation.state != "ROLLED_BACK") { "Already rolled back" }
        val preserveNewer = operation.state == "STALE" || operation.preserveNewerOnRollback
        val preserved = restore(target, operation, operation.state == "APPLIED", preserveNewer) { paths ->
            // Persist intent only after validating every backup/path, before changing any game file.
            save(operation.copy(state = "ROLLING_BACK", preserveNewerOnRollback = preserveNewer, preservedPaths = paths.toList()))
        }
        val note = if (preserved.isNotEmpty()) "Preserved newer files: ${preserved.sorted().joinToString()}" else operation.note
        save(operation.copy(state = "ROLLED_BACK", preserveNewerOnRollback = preserveNewer, preservedPaths = preserved.toList(), note = note))
    }
    private fun restore(
        target: FixTarget,
        operation: ToolOperation,
        enforceAppliedHash: Boolean,
        preserveNewer: Boolean = false,
        beforeRestore: (Set<String>) -> Unit = {},
    ): Set<String> {
        val preserved = operation.preservedPaths.toMutableSet()
        val alreadyOriginal = mutableSetOf<String>()
        // Validate EVERY backup and destination before making any rollback change.
        operation.entries.forEach { entry ->
            val dest = SafePaths.resolve(target.root, entry.path)
            if (entry.existed) {
                val backup = SafePaths.resolve(File(File(storage, operation.operationId), "backup"), entry.path)
                check(backup.isFile && hash(backup.readBytes()) == entry.originalHash) { "Missing or damaged backup: ${entry.path}" }
            }
            val regularOrMissing = !dest.exists() || dest.isFile
            val currentHash = if (dest.isFile) hash(dest.readBytes()) else null
            val acceptedHashes = if (enforceAppliedHash) setOf(entry.appliedHash) else setOf(entry.originalHash, entry.appliedHash)
            if (entry.path in preserved || (preserveNewer && (!regularOrMissing || currentHash !in acceptedHashes))) {
                preserved += entry.path
            } else {
                check(regularOrMissing) { "Destination changed type: ${entry.path}" }
                check(currentHash in acceptedHashes) { "File changed since apply; preserving newer data: ${entry.path}" }
                if (preserveNewer && currentHash == entry.originalHash) alreadyOriginal += entry.path
            }
        }
        beforeRestore(preserved)
        operation.entries.reversed().filter { it.path !in preserved && it.path !in alreadyOriginal }.forEach { entry ->
            val dest = SafePaths.resolve(target.root, entry.path)
            if (entry.existed) {
                durableWrite(dest, SafePaths.resolve(File(File(storage, operation.operationId), "backup"), entry.path).readBytes())
                dest.setLastModified(entry.modified)
                if (entry.permissions != null) Files.setPosixFilePermissions(dest.toPath(), PosixFilePermissions.fromString(entry.permissions))
                else dest.setExecutable(entry.executable, true)
            } else {
                check(!dest.exists() || dest.delete()) { "Cannot remove ${entry.path}" }
                syncDirectory(dest.parentFile)
            }
        }
        operation.createdDirectories.sortedByDescending { it.length }.forEach { path ->
            val dir = SafePaths.resolve(target.root, path)
            if (dir.isDirectory && dir.list().orEmpty().isEmpty()) { check(dir.delete()); syncDirectory(dir.parentFile) }
        }
        return preserved
    }
    private fun save(operation: ToolOperation) = durableWrite(File(File(storage, operation.operationId), "operation.json"), json.encodeToString(operation).toByteArray())
    companion object {
        fun hash(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        private fun hashFile(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        private fun permissions(file: File): String? = runCatching { PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())) }.getOrNull()
        internal fun durableWrite(file: File, bytes: ByteArray) {
            val missing = mutableListOf<File>()
            var parent = file.parentFile
            while (parent != null && !parent.exists()) { missing += parent; parent = parent.parentFile }
            check(file.parentFile!!.mkdirs() || file.parentFile!!.isDirectory)
            missing.asReversed().forEach { directory -> syncDirectory(directory.parentFile); syncDirectory(directory) }
            val temp = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
            try {
                val mode = if (file.exists()) permissions(file) else null
                FileOutputStream(temp).use {
                    it.write(bytes)
                    if (mode != null) Files.setPosixFilePermissions(temp.toPath(), PosixFilePermissions.fromString(mode))
                    it.fd.sync()
                }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                // Flush the rename as well as file content on filesystems supporting directory fsync.
                syncDirectory(file.parentFile)
            } finally { temp.delete() }
        }
        private fun syncDirectory(directory: File?) {
            if (directory != null) runCatching { FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) } }
        }
    }
}
