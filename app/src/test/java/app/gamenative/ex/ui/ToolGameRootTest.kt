package app.gamenative.ex.ui

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolGameRootTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun missingAppMetadataNeverFallsBackToSharedInstallParent() {
        val shared = temp.newFolder()
        var queried = false
        assertNull(ToolGameRoot.resolve("", "") { queried = true; shared.path })
        assertFalse(queried)
    }
    @Test fun explicitImportedDirectoryWorksWithoutCatalogMetadata() {
        val game = temp.newFolder()
        assertEquals(game.canonicalFile, ToolGameRoot.resolve("", game.path) { error("No default lookup needed") })
    }
    @Test fun metadataBackedGameResolvesItsExistingDirectory() {
        val game = temp.newFolder()
        assertEquals(game.canonicalFile, ToolGameRoot.resolve("Game", "") { game.path })
        assertNull(ToolGameRoot.resolve("Game", "") { game.resolve("not-installed").path })
    }
}
