package app.gamenative.ex.hubcap

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class HubcapDatabaseTest {
    @Test fun replacingRegistrationKeepsOneAppAndRemovalCascadesDepots() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HubcapDatabase::class.java).build()
        try {
            val dao = db.registrations()
            dao.replace(RegisteredApp(10, "First", 1L, null), listOf(RegisteredDepot(10, 11, "100", "ab".repeat(32), "/private/one", null)))
            dao.replace(RegisteredApp(10, "Second", 2L, "42"), listOf(RegisteredDepot(10, 12, "101", "ab".repeat(32), "/private/two", null)))
            val current = dao.get(10)!!
            assertEquals("Second", current.app.name)
            assertEquals(listOf(12), current.depots.map { it.depotId })
            dao.remove(10)
            assertNull(dao.get(10))
            assertEquals(0, dao.depotCount(10))
        } finally { db.close() }
    }
}
