package app.gamenative.ex.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable data class SaveBackup(val id: String, val gameId: String, val timestamp: Long, val folders: List<String>, val hashes: Map<String, String>, val rootPath: String)
/** Explicitly selected save/config folders only; no whole-game snapshots. */
class SaveBackupService(private val storage: File, private val journal: FixJournal) {
    private val json = Json { prettyPrint = true }
    init { check(storage.mkdirs() || storage.isDirectory) }
    fun list(gameId: String): List<SaveBackup> = storage.listFiles().orEmpty().mapNotNull { dir ->
        File(dir, "backup.json").takeIf { it.isFile }?.let { json.decodeFromString<SaveBackup>(it.readText()) }
    }.filter { it.gameId == gameId }.sortedByDescending { it.timestamp }
    fun backup(target: FixTarget, selectedFolders: List<String>): String = GameLocks.withLock(target.gameId) {
        require(selectedFolders.isNotEmpty()) { "Choose save or config folders" }
        val folders = selectedFolders.distinct()
        folders.forEach { require(SafePaths.resolve(target.root, it).isDirectory) { "Selected folder does not exist: $it" } }
        val files = folders.flatMap { SafePaths.files(SafePaths.resolve(target.root, it)) }.distinctBy { it.canonicalPath }
        require(files.sumOf { it.length() } <= 512L * 1024 * 1024) { "Selected saves exceed 512 MiB" }
        val id = UUID.randomUUID().toString(); val dir = File(storage, id); check(dir.mkdirs())
        try {
            val hashes = files.associate { file ->
                val path = file.canonicalFile.relativeTo(target.root.canonicalFile).invariantSeparatorsPath
                val bytes = file.readBytes(); FixJournal.durableWrite(SafePaths.resolve(File(dir, "files"), path), bytes)
                path to FixJournal.hash(bytes)
            }
            FixJournal.durableWrite(File(dir, "backup.json"), json.encodeToString(SaveBackup(id, target.gameId, System.currentTimeMillis(), folders, hashes, target.root.canonicalPath)).toByteArray())
            id
        } catch (e: Throwable) { dir.deleteRecursively(); throw e }
    }
    fun restore(target: FixTarget, backupId: String): FixReceipt = journal.applyComputed(target, "save-restore") {
        val backup = list(target.gameId).firstOrNull { it.id == backupId } ?: error("Backup not found")
        check(backup.rootPath == target.root.canonicalPath) { "Backup belongs to another folder" }
        val changes = mutableMapOf<String, ByteArray?>()
        backup.folders.forEach { folder ->
            val dir = SafePaths.resolve(target.root, folder)
            if (dir.exists()) SafePaths.files(dir).forEach { changes[it.canonicalFile.relativeTo(target.root.canonicalFile).invariantSeparatorsPath] = null }
        }
        backup.hashes.forEach { (path, hash) ->
            val file = SafePaths.resolve(File(File(storage, backupId), "files"), path)
            val bytes = file.readBytes(); check(FixJournal.hash(bytes) == hash) { "Save backup is damaged: $path" }; changes[path] = bytes
        }
        changes
    }
}

object SettingsTransfer {
    private val allowed = setOf("appTheme", "appLanguage", "containerLanguage", "downloadOnWifiOnly", "downloadSpeed", "showHiddenGamesByDefault", "theme", "language", "downloadConcurrency", "downloadWifiOnly", "autoUpdate", "showHiddenGames", "defaultFixProvider", "verifyDownloads", "keepScreenOn", "saveFolders")
    fun export(settings: Map<String, String>): String = buildJsonObject {
        put("version", 1); putJsonObject("settings") { settings.filterKeys { it in allowed }.forEach { (k, v) -> put(k, v) } }
    }.toString()
    fun import(document: String): Map<String, String> {
        require(document.length <= 64 * 1024) { "Settings file is too large" }
        val root = Json.parseToJsonElement(document).jsonObject
        require(root["version"]?.jsonPrimitive?.intOrNull == 1) { "Unsupported settings version" }
        return root.getValue("settings").jsonObject.filterKeys { it in allowed }.mapValues { (_, value) ->
            value.jsonPrimitive.content.also { require(it.length <= 512) }
        }.also { settings ->
            settings["downloadConcurrency"]?.let { require(it.toIntOrNull() in 1..16) { "Invalid download concurrency" } }
        }
    }
}
