package app.gamenative.ex.ui

import app.gamenative.ex.tools.SafePaths
import java.io.File

internal data class ToolExecutableSelection(val selected: String, val choices: List<String>, val message: String? = null)

/** Read-only selection. A tool must never silently replace a user's configured launch target. */
internal object ToolExecutableResolver {
    fun resolve(root: File?, configured: String, catalog: List<String>, scanned: List<String>, drives: Map<String, String> = emptyMap()): ToolExecutableSelection {
        if (root == null || !root.isDirectory) return ToolExecutableSelection("", emptyList(), "Install this game to detect its executable.")
        val base = root.canonicalFile
        fun relative(raw: String): String? = runCatching {
            val value = raw.trim().removeSurrounding("\"").replace('\\', '/').removePrefix("./")
            require(value.length <= 4096 && value.endsWith(".exe", true) && value.none { it.code < 32 || it == '"' })
            val candidate = when {
                Regex("^[A-Za-z]:/").containsMatchIn(value) -> {
                    val drive = value.substring(0, 1)
                    val mapped = drives.entries.firstOrNull { it.key.equals(drive, true) }?.value
                        ?: if (drive.equals("Z", true)) "/" else error("Unknown drive")
                    File(mapped, value.substring(3))
                }
                value.startsWith('/') -> File(value)
                else -> SafePaths.resolve(base, value)
            }
            // Permit aliases of the installation root (e.g. /sdcard), while retaining
            // every component inside it for SafePaths' traversal and symlink checks.
            val parts = mutableListOf<String>()
            var ancestor: File? = candidate.absoluteFile
            var relative: String? = null
            while (ancestor != null) {
                if (ancestor.canonicalFile == base) relative = parts.joinToString("/")
                parts.add(0, ancestor.name)
                ancestor = ancestor.parentFile
            }
            val confined = relative ?: error("Outside game folder")
            require(SafePaths.resolve(base, confined).isFile)
            confined
        }.getOrNull()
        val launch = catalog.mapNotNull(::relative).distinct()
        val local = scanned.mapNotNull(::relative).filterNot(::isHelper).distinct()
        val choices = (launch + local).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (configured.isNotBlank()) {
            val chosen = relative(configured)
            return if (chosen != null) ToolExecutableSelection(chosen, (listOf(chosen) + choices).distinct())
            else ToolExecutableSelection("", choices, "The configured executable is missing or outside this game folder. Choose an executable below.")
        }
        val candidates = launch.ifEmpty { local }
        return when (candidates.size) {
            1 -> ToolExecutableSelection(candidates.single(), choices)
            0 -> ToolExecutableSelection("", choices, "No game executable was found. Enter a path relative to the game folder.")
            else -> ToolExecutableSelection("", choices, "Several executables are available. Choose the one to use.")
        }
    }

    private fun isHelper(path: String): Boolean {
        val parts = path.lowercase().split('/')
        val name = parts.last()
        return parts.any { it in setOf("_commonredist", "redist", "redistributables", "__installer", ".steamidra") } ||
            listOf("unins", "uninstall", "unitycrashhandler", "crashreport", "steamclient_loader", "steamless").any { name.startsWith(it) } ||
            name in setOf("setup.exe", "install.exe", "dxsetup.exe", "vcredist_x86.exe", "vcredist_x64.exe")
    }
}
