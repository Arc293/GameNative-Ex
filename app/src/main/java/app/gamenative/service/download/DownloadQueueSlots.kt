package app.gamenative.service.download

/** Pure, synchronized FIFO slot ownership; generations prevent stale completion from removing a retry. */
internal class DownloadQueueSlots {
    data class Ticket(val key: String, val generation: Long)
    private val waiting = linkedMapOf<String, Ticket>()
    private val active = mutableSetOf<Ticket>()
    private var generation = 0L

    @Synchronized fun enqueue(key: String): Ticket = waiting.getOrPut(key) { Ticket(key, ++generation) }

    @Synchronized fun claimAvailable(capacity: Int): List<Ticket> {
        val available = (capacity.coerceIn(1, 4) - active.size).coerceAtLeast(0)
        val claims = waiting.values.asSequence().filter { it !in active }.take(available).toList()
        active.addAll(claims)
        return claims
    }

    @Synchronized fun remove(ticket: Ticket): Boolean {
        val owned = waiting[ticket.key] == ticket
        if (owned) waiting.remove(ticket.key)
        return active.remove(ticket) || owned
    }

    /** Hide a cancelled attempt from the queue while reserving its slot until native work exits. */
    @Synchronized fun retire(ticket: Ticket) {
        if (waiting[ticket.key] == ticket) waiting.remove(ticket.key)
    }

    @Synchronized fun contains(ticket: Ticket): Boolean = waiting[ticket.key] == ticket
    @Synchronized fun isActive(ticket: Ticket): Boolean = ticket in active
}
