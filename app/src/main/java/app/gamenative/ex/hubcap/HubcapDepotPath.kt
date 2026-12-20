package app.gamenative.ex.hubcap

/** Paths become filesystem names in the native downloader, so validate after filename decryption. */
internal object HubcapDepotPath {
    fun validate(path: String) {
        val normalized = path.replace('\\', '/')
        if (normalized.isBlank() || normalized.startsWith('/') || normalized.any { it == ':' || it.code < 32 } ||
            normalized.trimEnd('/').split('/').any { it.isEmpty() || it == "." || it == ".." }
        ) throw HubcapException("Depot manifest contains an unsafe file path")
    }

    /** Link targets are relative to the link's parent, so an in-root ../ is valid on Linux. */
    fun validateLink(path: String, target: String) {
        validate(path)
        val normalized = target.replace('\\', '/')
        if (normalized.isBlank() || normalized.startsWith('/') || normalized.any { it == ':' || it.code < 32 }) {
            throw HubcapException("Depot manifest contains an unsafe link target")
        }
        var depth = path.replace('\\', '/').trimEnd('/').split('/').size - 1
        normalized.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (depth == 0) throw HubcapException("Depot manifest link escapes its depot directory")
                    depth--
                }
                else -> depth++
            }
        }
    }
}
