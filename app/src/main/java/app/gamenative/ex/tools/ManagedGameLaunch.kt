package app.gamenative.ex.tools

import java.io.File

data class ManagedLaunchPlan(val arguments: String, val workingDirectory: File, val winePath: String)
object ManagedGameLaunch {
    fun plan(
        root: File,
        selectedExecutable: String,
        drives: Map<String, String>,
        coldClient: Boolean,
        catalogExecutable: String = "",
        catalogArguments: String = "",
        catalogWorkingDirectory: String = "",
    ): ManagedLaunchPlan {
        val executable = if (coldClient) "steamclient_loader_x64.exe" else selectedExecutable.replace('\\', '/').removePrefix("./")
        require(executable.none { it == '"' || it.code < 32 }) { "Invalid executable path" }
        require(SafePaths.resolve(root, executable).isFile) { "Executable does not exist: $executable" }
        val drive = drives.entries.firstOrNull { File(it.value).canonicalFile == root.canonicalFile }?.key
        require(drive == null || drive.matches(Regex("[A-Za-z]"))) { "Invalid drive mapping" }
        val base = if (drive != null) "$drive:" else "Z:${root.canonicalPath.replace('/', '\\')}"
        val matchesCatalog = !coldClient && executable.equals(catalogExecutable.replace('\\', '/').removePrefix("./"), true)
        val workingPath = if (coldClient) "" else if (matchesCatalog && catalogWorkingDirectory.isNotBlank()) {
            catalogWorkingDirectory.replace('\\', '/').removePrefix("./").trimEnd('/').takeUnless { it == "." }.orEmpty()
        } else executable.substringBeforeLast('/', "")
        val directory = if (workingPath.isBlank()) root else SafePaths.resolve(root, workingPath)
        require(directory.isDirectory) { "Working directory does not exist" }
        val launchArgs = if (matchesCatalog) catalogArguments.trim() else ""
        require(launchArgs.none { it.code < 32 }) { "Invalid launch arguments" }
        val command = "\"$base\\${executable.replace('/', '\\')}\"" + if (launchArgs.isNotBlank()) " $launchArgs" else ""
        return ManagedLaunchPlan(command, directory, "$base\\${workingPath.replace('/', '\\')}")
    }
}
