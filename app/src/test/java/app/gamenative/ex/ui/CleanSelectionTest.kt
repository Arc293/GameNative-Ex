package app.gamenative.ex.ui

import org.junit.Assert.*
import org.junit.Test

class CleanSelectionTest {
    @Test fun nothingIsSelectedUntilUserChoosesAndMultiplePlatformsCanBeSelected() {
        val selection = CleanSelection()
        assertTrue(selection.ids.isEmpty())
        assertEquals(setOf(10, 20), selection.toggle(10, true).toggle(20, true).ids)
    }
    @Test fun unavailableDepotsCannotBeSelectedAndSelectionCanBeRemoved() {
        assertTrue(CleanSelection().toggle(10, false).ids.isEmpty())
        assertTrue(CleanSelection().toggle(10, true).toggle(10, true).ids.isEmpty())
    }
}
