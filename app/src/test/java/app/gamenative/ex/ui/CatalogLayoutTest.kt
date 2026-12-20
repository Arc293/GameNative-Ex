package app.gamenative.ex.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29], qualifiers = "w800dp-h400dp-land-mdpi")
class CatalogLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun showCatalog(width: Int, height: Int) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(width.dp, height.dp)) {
                    CatalogLayout(
                        onBack = {},
                        onTab = {},
                        query = "",
                        offset = 0,
                        controls = {
                            Text("Search")
                            // More than a full viewport of quota, progress and connection controls.
                            repeat(12) { Text("Detail $it", Modifier.height(52.dp)) }
                            Text("Renew")
                        },
                    ) { compact ->
                        items(30) { index ->
                            HubCard("Game $index", "Manifest available", compact = compact) {
                                Text("Import", Modifier.height(48.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun shortLandscapeKeepsGamesVisibleWhileControlsScroll() {
        showCatalog(640, 260)
        compose.onNodeWithText("Search").assertIsDisplayed()
        compose.onNodeWithText("Game 0").assertIsDisplayed()
        compose.onNodeWithText("Renew").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Game 0").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.onNodeWithText("Game 20").assertIsDisplayed()
        compose.onNodeWithText("Renew").assertIsDisplayed()
    }

    @Test fun narrowWindowCanScrollPastControlsIntoResults() {
        showCatalog(300, 350)
        compose.onNodeWithText("Search").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText("Game 0").assertIsDisplayed()
        compose.onNodeWithText("Back").assertIsDisplayed()
    }
}
