package app.gamenative.ex.ui

import app.gamenative.enums.AppTheme

/** Entire document is decoded before the caller performs its first preference write. */
internal data class ValidatedSettings(
    val toolLanguage: String?, val saveFolders: String?, val appTheme: AppTheme?,
    val appLanguage: String?, val containerLanguage: String?, val wifiOnly: Boolean?,
    val downloadSpeed: Int?, val showHidden: Boolean?, val downloadConcurrency: Int?,
)

internal object SettingsImportValidation {
    // Matches the choices exposed by ContainerConfigDialog.
    private val containerLanguages = setOf(
        "arabic", "bulgarian", "schinese", "tchinese", "czech", "danish", "dutch", "english",
        "finnish", "french", "german", "greek", "hungarian", "italian", "japanese", "koreana",
        "norwegian", "polish", "portuguese", "brazilian", "romanian", "russian", "spanish",
        "latam", "swedish", "thai", "turkish", "ukrainian", "vietnamese",
    )
    fun validate(values: Map<String, String>, appLanguageCodes: Set<String>): ValidatedSettings {
        require(values.values.all { it.length <= 512 }) { "Settings value is too long" }
        fun bool(key: String) = values[key]?.let { it.toBooleanStrictOrNull() ?: error("Invalid $key setting") }
        fun integer(key: String, allowed: Set<Int>) = values[key]?.let {
            it.toIntOrNull()?.takeIf { number -> number in allowed } ?: error("Invalid $key setting")
        }
        val language = values["language"]?.also { require(it in containerLanguages) { "Invalid Goldberg language" } }
        val folders = values["saveFolders"]?.also { paths ->
            require(paths.isNotBlank()) { "Choose at least one default backup folder" }
            paths.split(',').map(String::trim).forEach { path ->
                require(path.isNotBlank() && !path.startsWith('/') && !path.contains('\\') && !path.contains(':') &&
                    path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c.code < 32 } }) {
                    "Backup folders must be relative paths without links or parent traversal"
                }
            }
        }
        val theme = values["appTheme"]?.let { value ->
            AppTheme.entries.firstOrNull { it.name == value } ?: error("Invalid app theme")
        }
        val appLanguage = values["appLanguage"]?.also { require(it in appLanguageCodes) { "Unsupported app language" } }
        val containerLanguage = values["containerLanguage"]?.also { require(it in containerLanguages) { "Unsupported container language" } }
        return ValidatedSettings(language, folders, theme, appLanguage, containerLanguage,
            bool("downloadOnWifiOnly"), integer("downloadSpeed", setOf(8, 16, 24, 32)),
            bool("showHiddenGamesByDefault"), integer("downloadConcurrency", setOf(1, 2, 3, 4)))
    }
}
