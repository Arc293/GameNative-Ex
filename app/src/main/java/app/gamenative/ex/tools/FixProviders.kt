package app.gamenative.ex.tools

import java.io.File
import java.net.URLEncoder
import kotlinx.serialization.json.*

abstract class FileFixProvider(protected val journal: FixJournal) : FixProvider {
    protected abstract fun changes(request: FixRequest): Map<String, ByteArray?>
    override fun preview(request: FixRequest): FixPreview {
        val paths = changes(request).keys.toList()
        paths.forEach { SafePaths.resolve(request.target.root, it) }
        return FixPreview(id, paths, journal.conflicts(request.target, id, paths))
    }
    override fun apply(request: FixRequest): FixReceipt = journal.applyComputed(request.target, id) { changes(request) }
    override fun rollback(target: FixTarget, operationId: String) = journal.rollback(target, operationId)
    protected fun payload(request: FixRequest, name: String): ByteArray {
        val root = requireNotNull(request.payloadDirectory) { "Import the $displayName tool payload first" }
        val matches = SafePaths.files(root).filter { it.name.equals(name, true) }
        require(matches.size == 1) { "Payload must contain exactly one $name (select the correct architecture)" }
        require(matches.single().length() <= 64L * 1024 * 1024) { "DLL payload exceeds 64 MiB" }
        return matches.single().readBytes().also { require(it.isNotEmpty()) { "Empty payload: $name" } }
    }
    protected fun relative(root: File, file: File) = file.canonicalFile.relativeTo(root.canonicalFile).invariantSeparatorsPath
    protected fun sibling(path: String, name: String) = path.substringBeforeLast('/', "").let { if (it.isEmpty()) name else "$it/$name" }
    protected fun dlcConfiguration(request: FixRequest): ByteArray {
        val ids = request.options["dlcIds"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(ids.all { it.matches(Regex("[0-9]+")) }) { "DLC ids must be comma-separated numbers" }
        return ("[app::dlcs]\nunlock_all=0\n" + ids.joinToString("\n") { "$it=DLC_$it" } + "\n").toByteArray()
    }
    protected fun appId(request: FixRequest): String = (request.options["appId"] ?: request.target.gameId).also { require(it.matches(Regex("[0-9]+"))) { "Numeric app id required" } }
}

class ImportedFixProvider(override val id: String, override val displayName: String, journal: FixJournal) : FileFixProvider(journal) {
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val root = requireNotNull(request.payloadDirectory) { "Import an extracted fix or archive first" }
        val files = SafePaths.files(root)
        require(files.sumOf { it.length() } <= 256L * 1024 * 1024) { "Fix exceeds 256 MiB" }
        return files.associate { relative(root, it) to it.readBytes() }
    }
    override fun preview(request: FixRequest): FixPreview {
        val url = if (id == "online-fix") onlineFixUrl(request.options["gameName"].orEmpty()) else null
        if (request.payloadDirectory == null) return FixPreview(id, emptyList(), warnings = listOf("Download the fix in your browser, then import its archive or extracted folder"), browserUrl = url)
        return super.preview(request).copy(browserUrl = url)
    }
    companion object {
        fun onlineFixUrl(gameName: String) = "https://online-fix.me/index.php?do=search&subaction=search&story=" + URLEncoder.encode(gameName, "UTF-8")
    }
}

/** Uses the same steampipe payloads as SteamUtils.replaceSteamApi, under journal protection. */
class GoldbergProvider(journal: FixJournal, private val bundledPayload: (String) -> ByteArray) : FileFixProvider(journal) {
    override val id = "goldberg"
    override val displayName = "Goldberg / gbe_fork"
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val app = appId(request)
        val language = request.options["language"] ?: "english"
        require(language.matches(Regex("[a-z_]+")))
        val files = SafePaths.files(request.target.root).filter { it.name.lowercase() in setOf("steam_api.dll", "steam_api64.dll") }
        require(files.isNotEmpty()) { "No Steam API DLL found in this game" }
        return buildMap {
            files.forEach { dll ->
                val path = relative(request.target.root, dll)
                put(path, if (request.payloadDirectory != null) payload(request, dll.name.lowercase()) else bundledPayload(dll.name.lowercase()))
                put(sibling(path, "steam_appid.txt"), app.toByteArray())
                put(sibling(path, "steam_settings/steam_appid.txt"), app.toByteArray())
                put(sibling(path, "steam_settings/configs.app.ini"), dlcConfiguration(request))
                put(sibling(path, "steam_settings/configs.user.ini"), "[user::general]\naccount_name=GameNative-Ex\nlanguage=$language\n".toByteArray())
            }
        }
    }
}

class ColdClientProvider(journal: FixJournal, private val defaultPayload: (() -> File)? = null) : FileFixProvider(journal) {
    override val id = "coldclient"
    override val displayName = "Goldberg ColdClient Loader"
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val exe = (request.options["executable"] ?: error("Choose the game executable"))
            .replace('\\', '/').removePrefix("./")
        require(SafePaths.resolve(request.target.root, exe).isFile) { "Executable not found" }
        require('"' !in exe) { "Invalid executable path" }
        val arguments = request.options["launchArguments"].orEmpty()
        require(arguments.none { Character.isISOControl(it) }) { "Invalid launch arguments" }
        require(request.options["workingDirectory"]?.firstOrNull() !in listOf('/', '\\')) { "Working directory must be relative to the game folder" }
        val working = request.options["workingDirectory"]?.takeIf { it.isNotBlank() }
            ?.replace('\\', '/')?.removePrefix("./")?.trimEnd('/')
            ?: exe.substringBeforeLast('/', ".")
        require('"' !in working) { "Invalid working directory" }
        val directory = if (working.isEmpty() || working == ".") request.target.root else SafePaths.resolve(request.target.root, working)
        require(directory.isDirectory) { "Working directory does not exist" }
        val language = request.options["language"] ?: "english"
        require(language.matches(Regex("[a-z_]+"))) { "Invalid language" }
        val app = appId(request)
        val ownedPayload = if (request.payloadDirectory == null) defaultPayload?.invoke() else null
        val effective = if (ownedPayload != null) request.copy(payloadDirectory = ownedPayload) else request
        try {
            return buildMap {
                put("steamclient.dll", payload(effective, "steamclient.dll"))
                put("steamclient64.dll", payload(effective, "steamclient64.dll"))
                put("steamclient_loader_x64.exe", payload(effective, "steamclient_loader_x64.exe"))
                val inject = request.options["injectExtraDlls"] == "true"
                if (inject) {
                    val payloadRoot = requireNotNull(effective.payloadDirectory)
                    val extras = SafePaths.files(payloadRoot).mapNotNull { file ->
                        val parts = relative(payloadRoot, file).split('/')
                        val index = parts.indexOfFirst { it.equals("extra_dlls", true) }
                        if (index < 0) null else Triple(parts.take(index + 1).joinToString("/"), parts.drop(index + 1).joinToString("/"), file)
                    }
                    require(extras.isNotEmpty()) { "Payload is missing extra_dlls required for DLL injection" }
                    require(extras.map { it.first }.distinct().size == 1) { "Payload contains multiple extra_dlls folders; select one ColdClient payload" }
                    require(extras.sumOf { it.third.length() } <= 256L * 1024 * 1024) { "Injection payload exceeds 256 MiB" }
                    extras.forEach { (_, path, file) ->
                        val destination = "extra_dlls/$path"
                        SafePaths.resolve(request.target.root, destination)
                        put(destination, file.readBytes())
                    }
                }
                val runDir = working.ifEmpty { "." }.replace('/', '\\')
                put("ColdClientLoader.ini", ("[SteamClient]\nExe=${exe.replace('/', '\\')}\nExeRunDir=$runDir\nExeCommandLine=$arguments\nAppId=$app\nSteamClientDll=steamclient.dll\nSteamClient64Dll=steamclient64.dll\n\n[Injection]\nIgnoreLoaderArchDifference=1\n" +
                    if (inject) "DllsToInjectFolder=extra_dlls\n" else "").toByteArray())
                put("steam_settings/steam_appid.txt", app.toByteArray())
                put("steam_settings/configs.app.ini", dlcConfiguration(request))
                put("steam_settings/configs.user.ini", "[user::general]\naccount_name=GameNative-Ex\nlanguage=$language\n".toByteArray())
            }
        } finally {
            ownedPayload?.deleteRecursively()
        }
    }
}

/** Runtime hook must unpack only the staged executable and return its output; it may not mutate the game. */
fun interface SteamlessRuntime { fun unpack(stagedExecutable: File): File }
class SteamlessProvider(journal: FixJournal, private val stagingRoot: File, private val runtime: SteamlessRuntime?, private val runtimeReady: () -> Boolean = { runtime != null }) : FileFixProvider(journal) {
    override val id = "steamless"
    override val displayName = "Steamless"
    private fun executable(request: FixRequest): Pair<String, File> {
        val path = request.options["executable"] ?: error("Choose the executable to unpack")
        return path to SafePaths.resolve(request.target.root, path).also { require(it.isFile && it.extension.equals("exe", true)) }
    }
    override fun preview(request: FixRequest): FixPreview {
        val path = executable(request).first
        return FixPreview(id, listOf(path), journal.conflicts(request.target, id, listOf(path)), if (!runtimeReady()) listOf("Start the Wine runtime before unpacking") else emptyList())
    }
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val runner = runtime ?: error("Wine runtime is not ready. Launch the game once, then use Steamless while its runtime is available")
        val (path, original) = executable(request)
        check(stagingRoot.mkdirs() || stagingRoot.isDirectory)
        val dir = FilesHelper.temporaryDirectory(stagingRoot, "steamless")
        try {
            require(original.length() <= 256L * 1024 * 1024) { "Executable exceeds 256 MiB" }
            val staged = File(dir, "input.exe"); original.copyTo(staged)
            val output = runner.unpack(staged)
            require(output.canonicalFile.toPath().startsWith(dir.canonicalFile.toPath()) && output.isFile && output.length() > 0) { "Steamless did not produce an unpacked executable" }
            return mapOf(path to output.readBytes())
        } finally { dir.deleteRecursively() }
    }
}

class DlcFixProvider(override val id: String, journal: FixJournal) : FileFixProvider(journal) {
    init { require(id in setOf("smokeapi", "creamapi", "uplay-r1", "uplay-r2")) }
    override val displayName = mapOf("smokeapi" to "SmokeAPI", "creamapi" to "CreamAPI", "uplay-r1" to "Uplay R1", "uplay-r2" to "Uplay R2").getValue(id)
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val app = appId(request)
        val dlcs = request.options["dlcIds"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(dlcs.all { it.matches(Regex("[0-9]+")) }) { "DLC ids must be comma-separated numbers" }
        val names = when (id) { "uplay-r1" -> setOf("uplay_r1_loader.dll"); "uplay-r2" -> setOf("upc_r2_loader.dll"); else -> setOf("steam_api.dll", "steam_api64.dll") }
        val targets = SafePaths.files(request.target.root).filter { it.name.lowercase() in names }
        require(targets.isNotEmpty()) { "No compatible DLL found" }
        return buildMap {
            targets.forEach { dll ->
                val path = relative(request.target.root, dll)
                val sourceName = when (id) { "smokeapi" -> if (dll.name.contains("64")) "smoke_api64.dll" else "smoke_api32.dll"; "uplay-r2" -> "UplayR2Unlocker.dll"; else -> dll.name }
                put(path, payload(request, sourceName))
                val backupPath = sibling(path, dll.name.substringBeforeLast('.') + "_o.dll")
                check(!SafePaths.resolve(request.target.root, backupPath).exists()) { "Existing DLL backup found; uninstall the previous tool first" }
                put(backupPath, dll.readBytes())
                val config = when (id) {
                    "creamapi" -> "cream_api.ini" to "[steam]\nappid=$app\nunlockall=false\norgapi=steam_api_o.dll\norgapi64=steam_api64_o.dll\nextraprotection=false\nforceoffline=false\n\n[steam_misc]\ndisableuserinterface=false\n\n[dlc]\n${dlcs.joinToString("\n") { "$it=DLC_$it" }}\n"
                    "smokeapi" -> "SmokeAPI.config.json" to buildJsonObject {
                        put("\$version", 4); put("logging", false); put("log_steam_http", false); put("default_app_status", "unlocked")
                        putJsonObject("override_app_status") {}; putJsonObject("override_dlc_status") {}; put("auto_inject_inventory", true)
                        putJsonArray("extra_inventory_items") {}; putJsonObject("extra_dlcs") { dlcs.forEach { putJsonObject(it) {} } }
                    }.toString()
                    else -> (if (id == "uplay-r1") "UplayR1Unlocker.jsonc" else "UplayR2Unlocker.jsonc") to "{\"logging\":false,\"lang\":\"default\",\"blacklist\":[]}"
                }
                put(sibling(path, config.first), config.second.toByteArray())
            }
        }
    }
    fun status(target: FixTarget): List<ToolOperation> = journal.history(target.gameId).filter { it.providerId == id && it.state != "ROLLED_BACK" }
}

internal object FilesHelper {
    fun temporaryDirectory(parent: File, prefix: String): File = java.nio.file.Files.createTempDirectory(parent.toPath(), prefix).toFile()
}

/** denuvosanctuary ColdLoader mode: native proxy DLL next to the original executable. */
class ColdLoaderProvider(journal: FixJournal) : FileFixProvider(journal) {
    override val id = "coldloader"
    override val displayName = "Goldberg ColdLoader DLL"
    override fun changes(request: FixRequest): Map<String, ByteArray?> {
        val path = request.options["executable"] ?: error("Choose the game executable")
        val exe = SafePaths.resolve(request.target.root, path)
        val arch = java.io.RandomAccessFile(exe, "r").use { file ->
            require(file.length() >= 64 && file.readUnsignedByte() == 0x4d && file.readUnsignedByte() == 0x5a) { "Choose a Windows PE executable" }
            file.seek(60); val header = java.lang.Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL
            require(header <= file.length() - 6) { "Invalid executable header" }
            file.seek(header); require(file.readInt() == 0x50450000) { "Invalid PE signature" }
            val machine = java.lang.Short.reverseBytes(file.readShort()).toInt() and 0xffff
            when (machine) { 0x8664 -> "x64"; 0x14c -> "x86"; else -> error("Unsupported executable architecture") }
        }
        val imported = requireNotNull(request.payloadDirectory) { "Import a ColdLoader payload" }
        val names = SafePaths.files(imported).map { it.name.lowercase() }.toSet()
        fun select(vararg candidates: String): String = candidates.firstOrNull { it.lowercase() in names } ?: error("Payload missing ${candidates.joinToString(" or ")}")
        val loader = select("coldloader_$arch.dll", "coldloader.dll")
        val proxy = select("version_$arch.dll", "version.dll", "winmm_$arch.dll", "winmm.dll")
        val proxyName = if (proxy.startsWith("version")) "version.dll" else "winmm.dll"
        val client = if (arch == "x64") "steamclient64.dll" else "steamclient.dll"
        val app = appId(request)
        return mapOf(
            sibling(path, "coldloader.dll") to payload(request, loader),
            sibling(path, proxyName) to payload(request, proxy),
            sibling(path, client) to payload(request, client),
            sibling(path, "coldloader.ini") to "[ColdLoader]\nAppId=$app\nSteamClient=$client\n".toByteArray(),
            sibling(path, "steam_settings/steam_appid.txt") to app.toByteArray(),
            sibling(path, "steam_settings/configs.app.ini") to dlcConfiguration(request),
        )
    }
}
