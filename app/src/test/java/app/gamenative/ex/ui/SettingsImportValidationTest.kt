package app.gamenative.ex.ui

import app.gamenative.enums.AppTheme
import org.junit.Assert.*
import org.junit.Test

class SettingsImportValidationTest {
    private val languages = setOf("", "en", "pt-BR")
    @Test fun decodesCompleteSnapshotBeforeApplication() {
        val result = SettingsImportValidation.validate(mapOf(
            "language" to "english", "saveFolders" to "saves,xuser/AppData/Roaming",
            "appTheme" to "AMOLED", "appLanguage" to "pt-BR", "containerLanguage" to "german",
            "downloadOnWifiOnly" to "true", "downloadSpeed" to "24",
            "showHiddenGamesByDefault" to "false", "downloadConcurrency" to "4",
        ), languages)
        assertEquals(AppTheme.AMOLED, result.appTheme)
        assertEquals("pt-BR", result.appLanguage)
        assertEquals("german", result.containerLanguage)
        assertEquals(true, result.wifiOnly)
        assertEquals(24, result.downloadSpeed)
        assertEquals(false, result.showHidden)
        assertEquals(4, result.downloadConcurrency)
    }
    @Test fun malformedEnumsBooleansRangesAndLanguagesRejectWholeImport() {
        val invalid = listOf(
            "appTheme" to "SEPia", "appLanguage" to "not-a-language", "containerLanguage" to "unknown",
            "language" to "invalid", "downloadOnWifiOnly" to "yes", "showHiddenGamesByDefault" to "FALSE",
            "downloadSpeed" to "0", "downloadSpeed" to "9", "downloadConcurrency" to "5",
            "downloadConcurrency" to "0", "downloadConcurrency" to "many",
        )
        invalid.forEach { (key, value) ->
            var reachedApplication = false
            val outcome = runCatching {
                SettingsImportValidation.validate(mapOf("language" to "english", key to value), languages)
                reachedApplication = true
            }
            assertTrue("$key=$value must fail", outcome.isFailure)
            assertFalse("No preference application after $key=$value", reachedApplication)
        }
    }
    @Test fun backupPathsCannotExportAnAbsoluteLocationOrTraverseParents() {
        listOf("/sdcard/private", "../private", "saves/../../private", "C:\\Users", "saves,,config", "").forEach { path ->
            assertTrue(SettingsImportValidation.validateFailure(mapOf("saveFolders" to path), languages))
        }
    }
    @Test fun partialDocumentsDoNotResetOmittedPreferencesAndSystemLocaleIsValid() {
        val result = SettingsImportValidation.validate(mapOf("appLanguage" to ""), languages)
        assertEquals("", result.appLanguage)
        assertNull(result.appTheme)
        assertNull(result.downloadConcurrency)
        assertNull(result.wifiOnly)
        assertNull(result.toolLanguage)
    }
    private fun SettingsImportValidation.validateFailure(values: Map<String, String>, languages: Set<String>) =
        runCatching { validate(values, languages) }.isFailure
}
