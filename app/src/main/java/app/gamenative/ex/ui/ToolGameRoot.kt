package app.gamenative.ex.ui

import java.io.File

internal object ToolGameRoot {
    fun resolve(installName: String, importedPath: String, defaultPath: () -> String): File? {
        val path = if (importedPath.isNotBlank()) importedPath else {
            if (installName.isBlank() || installName in listOf(".", "..")) return null
            defaultPath()
        }
        return path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }?.canonicalFile
    }
}
