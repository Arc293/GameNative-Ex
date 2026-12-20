package app.gamenative.service.download

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DownloadQueueSlotsTest {
    @Test fun capacitiesOneTwoAndFourAreRespected() {
        for (capacity in listOf(1, 2, 4)) {
            val queue = DownloadQueueSlots()
            repeat(8) { queue.enqueue("$it") }
            assertEquals(capacity, queue.claimAvailable(capacity).size)
            assertTrue(queue.claimAvailable(capacity).isEmpty())
        }
    }
    @Test fun completionResumesInFifoOrder() {
        val queue = DownloadQueueSlots()
        val a = queue.enqueue("a"); queue.enqueue("b"); queue.enqueue("c")
        assertEquals(listOf("a", "b"), queue.claimAvailable(2).map { it.key })
        queue.remove(a)
        assertEquals(listOf("c"), queue.claimAvailable(2).map { it.key })
    }
    @Test fun duplicateEntriesKeepOneGenerationAndSlot() {
        val queue = DownloadQueueSlots()
        val ticket = queue.enqueue("a")
        assertEquals(ticket, queue.enqueue("a"))
        assertEquals(1, queue.claimAvailable(4).size)
    }
    @Test fun removedQueuedItemNeverStarts() {
        val queue = DownloadQueueSlots()
        queue.enqueue("a"); val b = queue.enqueue("b"); queue.enqueue("c")
        queue.remove(b)
        assertEquals(listOf("a", "c"), queue.claimAvailable(4).map { it.key })
    }
    @Test fun staleFinishCannotRemoveNewAttempt() {
        val queue = DownloadQueueSlots()
        val first = queue.enqueue("a"); queue.claimAvailable(1); queue.remove(first)
        val next = queue.enqueue("a")
        assertFalse(queue.remove(first))
        assertTrue(queue.contains(next)); assertFalse(queue.contains(first))
    }
    @Test fun capacityReductionDoesNotPreemptExistingWorkers() {
        val queue = DownloadQueueSlots()
        val tickets = (0..4).map { queue.enqueue("$it") }
        queue.claimAvailable(4)
        assertTrue(queue.claimAvailable(1).isEmpty())
        tickets.take(3).forEach { queue.remove(it) }
        assertTrue(queue.claimAvailable(1).isEmpty())
        queue.remove(tickets[3])
        assertEquals(listOf("4"), queue.claimAvailable(1).map { it.key })
    }
    @Test fun simultaneousClaimsCannotOversubscribeOrDuplicate() {
        val queue = DownloadQueueSlots()
        repeat(100) { queue.enqueue("$it") }
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val calls = (0..15).map { executor.submit<List<DownloadQueueSlots.Ticket>> { start.await(); queue.claimAvailable(4) } }
            start.countDown()
            val claims = calls.flatMap { it.get(2, TimeUnit.SECONDS) }
            assertEquals(4, claims.size); assertEquals(4, claims.toSet().size)
        } finally { executor.shutdownNow() }
    }
    @Test fun claimingAlreadyActiveDoesNotRestartIt() {
        val queue = DownloadQueueSlots()
        val ticket = queue.enqueue("a")
        queue.claimAvailable(2)
        assertTrue(queue.isActive(ticket)); assertTrue(queue.claimAvailable(2).isEmpty())
    }

    @Test fun cancelledActiveTransferRetainsSlotUntilItsJobStops() {
        val queue = DownloadQueueSlots()
        val first = queue.enqueue("a"); queue.enqueue("b"); queue.claimAvailable(1)
        queue.retire(first)
        assertTrue(queue.claimAvailable(1).isEmpty())
        queue.remove(first)
        assertEquals(listOf("b"), queue.claimAvailable(1).map { it.key })
    }

    @Test fun retiringAttemptCanBeRequeuedWithoutStaleCompletionRemovingIt() {
        val queue = DownloadQueueSlots()
        val first = queue.enqueue("a"); queue.claimAvailable(1); queue.retire(first)
        val next = queue.enqueue("a")
        assertNotEquals(first, next)
        queue.remove(first)
        assertTrue(queue.contains(next))
        assertEquals(listOf(next), queue.claimAvailable(1))
    }
}
