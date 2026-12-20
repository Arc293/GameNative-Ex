package app.gamenative.ex.hubcap

import org.junit.Assert.*
import org.junit.Test

class CatalogCurationTest {
    @Test fun hidesStructuralDlcAndNonWindowsButKeepsStandaloneRereleases() {
        val rows = listOf(
            HubcapGame(1,"Game",appType="game"),
            HubcapGame(2,"Innocent title",parentAppId=1),
            HubcapGame(3,"Enhanced Edition",appType="rerelease",parentAppId=1),
            HubcapGame(4,"Editor",appType="tool"),
            HubcapGame(5,"Mac port",platforms=listOf("macos")),
            HubcapGame(6,"Unknown classic"),
            HubcapGame(7,"Delisted content",storeUnavailable=true),
            HubcapGame(8,"Game Demo",appType="demo"),
            HubcapGame(9,"Windows/Linux",platforms=listOf("windows","linux")),
            HubcapGame(10,"DLC",appType="dlc"),
        )
        assertEquals(listOf(1,3,6,8,9),CatalogCuration.visible(rows).map { it.appId })
        assertEquals(rows,CatalogCuration.visible(rows,showOther=true))
        assertEquals(2,CatalogCuration.visible(rows,"2").first().appId)
    }
    @Test fun explicitGameTypeBeatsNameFallbackAndDuplicateIdsOnlyAppearOnce() {
        val game=HubcapGame(7,"Soundtrack Adventure",appType="game")
        assertEquals(listOf(game),CatalogCuration.visible(listOf(game,game)))
    }

    @Test fun hidesObviousExtrasWithoutMistakingStandaloneGameNames() {
        val rows = listOf("Vampire Survivors Soundtrack", "Vampire Survivors", "Game - Digital Artbook", "DLC Quest", "OSTrich", "Game - Music Pack")
            .mapIndexed { i, name -> HubcapGame(i + 1, name) }
        assertEquals(listOf("Vampire Survivors", "DLC Quest", "OSTrich"), CatalogCuration.visible(rows).map { it.name })
        assertEquals(rows, CatalogCuration.visible(rows, showOther = true))
    }
    @Test fun ranksExactThenPrefixThenTokenThenSubstringWithoutLosingUnicode() {
        val rows = listOf("The Batman LEGO Adventure", "LEGO® Batman™", "LEGO Batman: Sequel", "Other title")
            .mapIndexed { i, name -> HubcapGame(i + 1, name) }
        assertEquals(listOf(2, 3, 1, 4), CatalogCuration.visible(rows, "lego batman").map { it.appId })
        val unicode = listOf(HubcapGame(1,"Another title"), HubcapGame(2,"龍が如く"))
        assertEquals(2, CatalogCuration.visible(unicode,"龍が如く").first().appId)
    }
    @Test fun explicitAppIdCanRevealHiddenEntryAndNormalBrowsePreservesServerOrder() {
        val rows = listOf(HubcapGame(1,"Game Soundtrack"), HubcapGame(2,"Z game"), HubcapGame(3,"A game"))
        assertEquals(listOf(2,3), CatalogCuration.visible(rows).map { it.appId })
        assertEquals(1, CatalogCuration.visible(rows,"1").first().appId)
    }
}
