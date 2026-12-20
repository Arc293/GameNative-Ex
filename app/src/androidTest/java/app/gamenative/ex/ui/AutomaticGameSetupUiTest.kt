package app.gamenative.ex.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.gamenative.ex.GameNativeSetup
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AutomaticGameSetupUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val first = 900000111
    private val second = 900000112
    private val prefs get() = context.getSharedPreferences("steamidra-game-setup", 0)
    private val root = File(context.cacheDir, "automatic-mode-ui-fixture")
    @Before fun setup() { clear(); root.mkdirs() }
    @After fun clear() {
        prefs.edit().remove("automatic_$first").remove("automatic_$second").commit()
        root.deleteRecursively()
    }
    @Test fun automaticIsDefaultAndManualModePersistsPerGame() {
        fun game(id: Int) = ToolGameContext(id, "Mode $id", root, null,
            ToolExecutableSelection("game.exe", listOf("game.exe")), DlcStatus(emptyList(), emptyList(), emptyList(), emptyList()))
        compose.setContent { MaterialTheme {
            ToolsGameEntry(first, true, { listOf(ToolGameChoice(first, "First"), ToolGameChoice(second, "Second")) }, { game(it) })
        } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Automatic GameNative setup") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        val toggle = compose.onNodeWithContentDescription("Automatic GameNative setup")
        toggle.assertIsOn().performClick()
        compose.onNodeWithText("Restore and disable").performClick()
        compose.waitUntil(10_000) { !GameNativeSetup.isAutomatic(context, first) }
        toggle.assertIsOff()
        compose.onNodeWithText("Change game").performClick()
        compose.onNodeWithText("Second · $second").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Steam $second").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Automatic GameNative setup") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Automatic GameNative setup").assertIsOn()
        compose.onNodeWithText("Change game").performClick()
        compose.onNodeWithText("First · $first").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Steam $first").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Automatic GameNative setup").assertIsOff().performClick()
        compose.waitUntil(10_000) { GameNativeSetup.isAutomatic(context, first) }
        compose.onNodeWithContentDescription("Automatic GameNative setup").assertIsOn()
    }
}
