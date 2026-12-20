package app.gamenative.ex.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Rule
import org.junit.Test

class CrakFilesPreviewTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val id = 900000221
    private val prefs get() = context.getSharedPreferences("steamidra-game-setup", 0)
    private val root = File(context.cacheDir, "crak-preview-${UUID.randomUUID()}").apply { mkdirs() }
    @After fun cleanup() { prefs.edit().remove("automatic_$id").commit(); root.deleteRecursively() }

    private fun open(automatic: Boolean, installed: Boolean = true, payload: File? = null) {
        prefs.edit().putBoolean("automatic_$id", automatic).commit()
        val game = ToolGameContext(id, "Crak fixture", root.takeIf { installed }, null,
            ToolExecutableSelection("game.exe", emptyList()), DlcStatus(emptyList(), emptyList(), emptyList(), emptyList()))
        compose.setContent { MaterialTheme { GameToolsContent(game, null, payload) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Automatic GameNative setup") and
            if (automatic) isOn() else isOff()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("CrakFiles") and hasClickAction()).performScrollTo().performClick()
    }
    @Test fun missingPayloadExplainsHowToPreview() {
        open(false)
        compose.onNodeWithText("Preview").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Download a CrakFiles file or import an archive before previewing.").assertIsDisplayed()
    }
    @Test fun automaticModeExplainedBesidePreview() {
        open(true)
        compose.onNodeWithText("Preview").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Turn off Automatic GameNative setup above to preview manual fixes.").assertIsDisplayed()
    }
    @Test fun uninstalledGameExplainedBesidePreview() {
        open(false, false)
        compose.onNodeWithText("Preview").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Install this game before previewing fixes.").assertIsDisplayed()
    }
    @Test fun validPayloadShowsReviewWithoutApplyingFiles() {
        val payload = File(root, "fixture-payload").apply { mkdirs() }
        File(payload, "fixture.dll").writeText("local test fixture")
        open(false, payload = payload)
        compose.onNodeWithText("Preview").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Apply CrakFiles?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("fixture.dll").assertIsDisplayed()
        compose.onNodeWithText("Apply", substring = false).assertIsEnabled()
        org.junit.Assert.assertFalse(File(root, "fixture.dll").exists())
        compose.onNodeWithText("Cancel").performClick()
        org.junit.Assert.assertFalse(File(root, "fixture.dll").exists())
    }

    @Test fun previewErrorRemainsVisibleWhenScrolled() {
        open(false, payload = File(root, "missing-payload"))
        compose.onNodeWithText("Preview").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Select a regular folder").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Select a regular folder").assertIsDisplayed()
        compose.onNodeWithText("Apply CrakFiles?").assertDoesNotExist()
    }

}
