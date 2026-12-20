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

class ToolsGameContextTest {
    @get:Rule val compose = createComposeRule()
    private val root = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "tool-context-test-${UUID.randomUUID()}").apply { mkdirs() }
    private fun game(id: Int, name: String, exe: String) = ToolGameContext(
        id, name, root, null, ToolExecutableSelection(exe, listOf(exe, "alternative.exe")),
        DlcStatus(listOf("Depot 11 · manifest 100"), listOf(201, 202), listOf(201), listOf(11)),
    )
    @After fun cleanup() { root.deleteRecursively() }

    @Test fun contextPrefillsProvidersAndResetsOverridesWhenGameChanges() {
        val first = game(900000001, "Context First", "first.exe")
        val second = game(900000002, "Context Second", "second.exe")
        compose.setContent {
            MaterialTheme {
                ToolsGameEntry(first.appId, true,
                    loadGames = { listOf(ToolGameChoice(first.appId, first.name), ToolGameChoice(second.appId, second.name)) },
                    loadGame = { if (it == first.appId) first else second },
                )
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Steam ${first.appId}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Game name for browser search").assertTextContains(first.name)
        provider("Steamless")
        compose.onNodeWithText("Executable path relative to game folder").assertTextContains("first.exe").performTextReplacement("custom.exe")
        provider("Goldberg ColdClient Loader")
        compose.onNodeWithText("Executable path relative to game folder").assertTextContains("custom.exe")
        compose.onNodeWithText("DLC app IDs, separated by commas").assertTextContains("201")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("Change game").performClick()
        compose.onNodeWithText("Context Second · 900000002").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Steam ${second.appId}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Game name for browser search").assertTextContains(second.name)
        provider("Steamless")
        compose.onNodeWithText("Executable path relative to game folder").assertTextContains("second.exe")
        compose.onNodeWithText("Choose executable").performScrollTo().performClick()
        compose.onNodeWithText("alternative.exe").performClick()
        compose.onNodeWithText("Executable path relative to game folder").assertTextContains("alternative.exe")
    }

    @Test fun standaloneToolsRequiresSelectionAndLoadsDlcWithoutCheckButton() {
        val game = game(900000003, "Context Standalone", "game.exe")
        compose.setContent {
            MaterialTheme {
                ToolsGameEntry(null, true, { listOf(ToolGameChoice(game.appId, game.name)) }, { game })
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Context Standalone · 900000003").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Context Standalone · 900000003").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Steam ${game.appId}").fetchSemanticsNodes().isNotEmpty() }
        provider("CrakFiles")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("CrakFiles game search"))
        compose.onNodeWithText("CrakFiles game search").assertTextContains(game.name)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Installed selected DLC IDs: 201"))
        compose.onNodeWithText("Installed selected DLC IDs: 201").assertExists()
    }

    private fun provider(name: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNode(hasText(name) and hasClickAction()).performScrollTo().performClick()
    }
}
