package app.gamenative.ex.clean

/**
 * Only fixed public messages cross the native/network error boundary; URLs and tokens cannot leak.
 */
internal object CleanFailure {
    fun reason(message: String?): String {
        val value = message.orEmpty().lowercase()
        return when {
            "sign in" in value || "logged in" in value || "session expired" in value ->
                "Sign in to Steam before downloading"
            "unsafe" in value || "path escape" in value ->
                "Depot contains an unsafe path; download was stopped"
            "symlink" in value || "symbolic link" in value ->
                "Destination filesystem does not support required symbolic links"
            "case-sensitive" in value ||
                "case sensitive" in value ||
                "case collision" in value ||
                "distinct letter case" in value ->
                "Destination filesystem must support distinct letter case in filenames"
            "space" in value || "enospc" in value -> "Insufficient free space at destination"
            "unavailable" in value &&
                ("directory" in value || "volume" in value || "destination" in value) ->
                "Original destination directory or volume is unavailable"
            "writ" in value || "permission" in value || "eacces" in value ->
                "Destination is not writable or storage permission was revoked"
            "key" in value ||
                "denied" in value ||
                "access" in value ||
                "403" in value ||
                "401" in value -> "Steam denied depot access; check the selected source and login"
            "manifest" in value -> "The pinned depot manifest is unavailable or invalid"
            "hash" in value || "checksum" in value || "integrity" in value ->
                "Downloaded data failed integrity verification; resume to retry"
            "connect" in value || "cdn" in value || "network" in value || "timeout" in value ->
                "Steam CDN connection failed; reconnect and resume"
            "native" in value ->
                "Native download engine could not start; restart the app and resume"
            else -> "Depot download failed; check storage and Steam connection, then resume"
        }
    }
}
