package app.gamenative.service.download

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadWorkerBudgetTest {
    @Test fun twoGamesShareFastNetworkBudget() { assertEquals(16, DownloadWorkerBudget.network(24, 2)) }
    @Test fun fourGamesShareBlazingNetworkBudget() { assertEquals(32, DownloadWorkerBudget.network(32, 4)) }
    @Test fun singleGameRetainsExistingTier() { assertEquals(128, DownloadWorkerBudget.network(32, 1)) }
    @Test fun processWorkersShareCoresButKeepAtLeastOnePerGame() { assertEquals(2, DownloadWorkerBudget.processing(32, 12, 4)); assertEquals(1, DownloadWorkerBudget.processing(8, 2, 4)) }
    @Test fun boundsInvalidConcurrency() { assertEquals(6, DownloadWorkerBudget.network(8, 0)); assertEquals(1, DownloadWorkerBudget.network(8, 10)) }
}
