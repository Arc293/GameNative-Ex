package app.gamenative.service.cloud

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SteamSaveArchiveTest {
    private val data = ByteArray(20000) { it.toByte() }
    private val hash = MessageDigest.getInstance("SHA-1").digest(data)

    private fun zip(write: ZipOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { it.write() }
        return bytes.toByteArray()
    }

    @Test fun preservesRemotePathsAndUnwrapsSteamCompression() {
        val wrapped = zip {
            putNextEntry(ZipEntry("../ignored"))
            write(data)
        }
        val result = zip {
            writeSteamSave(steamSavePath("", "slot"), data.inputStream(), false, data.size.toLong(), hash)
            writeSteamSave(steamSavePath("%Docs%/game/", "dir\\slot"), wrapped.inputStream(), true, data.size.toLong(), hash)
        }
        ZipInputStream(result.inputStream()).use {
            for (name in listOf("slot", "%Docs%/game/dir/slot")) {
                assertEquals(name, it.nextEntry.name)
                assertArrayEquals(data, it.readBytes())
            }
            assertEquals(null, it.nextEntry)
        }
    }

    @Test fun rejectsUnsafeNames() {
        for (path in listOf("", "../slot", "a\\..\\slot", "/root", "C:\\slot", "x/./slot")) {
            assertThrows(IllegalArgumentException::class.java) { steamSavePath("", path) }
        }
        assertThrows(IllegalArgumentException::class.java) { steamSavePath("/root", "slot") }
    }

    @Test fun rejectsTruncatedOversizedOrCorruptFiles() {
        for (size in listOf(19999L, 20001L)) {
            assertThrows(IllegalStateException::class.java) {
                zip { writeSteamSave("save", data.inputStream(), false, size, hash) }
            }
        }
        assertThrows(IllegalStateException::class.java) {
            zip { writeSteamSave("save", data.inputStream(), false, 20000L, ByteArray(20)) }
        }
    }
}
