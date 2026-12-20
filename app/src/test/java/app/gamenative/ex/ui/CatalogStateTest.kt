package app.gamenative.ex.ui

import app.gamenative.ex.hubcap.HubcapGame
import org.junit.Assert.*
import org.junit.Test

class CatalogStateTest {
    @Test fun completelyFilteredPageStillAllowsNextSourcePage() {
        val state = CatalogState(games = (1..40).map { HubcapGame(it,"DLC $it",appType="dlc") },total=81)
        assertTrue(state.visibleGames.isEmpty())
        assertEquals(40,state.hiddenCount)
        assertTrue(state.hasNext)
        assertFalse(state.copy(offset=80,games=listOf(HubcapGame(81,"Final Soundtrack"))).hasNext)
    }
    @Test fun togglingOtherEntriesKeepsFetchedPageAndDoesNotLoseSourceCount() {
        val state=CatalogState(games=listOf(HubcapGame(1,"Game"),HubcapGame(2,"Game Soundtrack")),offset=40,total=82)
        assertEquals(1,state.visibleGames.size)
        val all=state.copy(showOtherEntries=true)
        assertEquals(2,all.visibleGames.size)
        assertSame(state.games,all.games)
        assertEquals(40,all.offset)
        assertEquals(82,all.total)
        assertEquals(0,all.hiddenCount)
    }
    @Test fun numericAppIdResultNeverPaginatesIntoLibrary() {
        assertFalse(CatalogState(query="100",games=listOf(HubcapGame(100,"Game")),total=999).hasNext)
    }
}
