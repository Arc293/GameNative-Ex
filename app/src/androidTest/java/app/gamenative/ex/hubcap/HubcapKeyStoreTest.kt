package app.gamenative.ex.hubcap

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class HubcapKeyStoreTest {
    @Test fun credentialRoundTripsWithoutPlaintextAndClears() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.noBackupFilesDir, "hubcap-key-test-${UUID.randomUUID()}")
        val store = HubcapKeyStore(file)
        try {
            store.save("smm_test_secret")
            assertEquals("smm_test_secret", store.read())
            assertFalse(file.readBytes().decodeToString().contains("smm_test_secret"))
            store.save("")
            assertNull(store.read())
        } finally { file.delete() }
    }
}
