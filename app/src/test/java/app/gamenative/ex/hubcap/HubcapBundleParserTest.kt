package app.gamenative.ex.hubcap

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HubcapBundleParserTest {
    private val key = "12".repeat(32)
    private val lua get() = "addappid(10)\naddappid(11, 1, \"$key\")\nsetManifestid(11, \"18446744073709551615\", 0)"

    @Test fun preservesUnsignedManifestAndDepotKey() {
        val parsed = HubcapLuaParser.parse(lua, 10)
        assertEquals("18446744073709551615", parsed.depots.single().manifestId)
        assertEquals(key, parsed.depots.single().depotKeyHex)
    }

    @Test fun acceptsWhitespaceCommentsAndSingleQuotes() {
        val parsed = HubcapLuaParser.parse("-- game\naddappid ( 10 ); -- ok\naddappid(11,0,'$key')\nsetManifestid(11,'100')", 10)
        assertEquals("100", parsed.depots.single().manifestId)
    }

    @Test fun acceptsNonzeroManifestSizeFromHubcap() {
        // Vampire Survivors' live Hubcap bundle uses this optional size argument.
        val parsed = HubcapLuaParser.parse(lua.replace(", 0)", ", 1224291565)"), 10)
        assertEquals("18446744073709551615", parsed.depots.single().manifestId)
        assertEquals(key, parsed.depots.single().depotKeyHex)
    }

    @Test fun acceptsManifestSizeBeyondSignedIntegerRange() {
        val parsed = HubcapLuaParser.parse(lua.replace(", 0)", ", 13789896785)"), 10)
        assertEquals("18446744073709551615", parsed.depots.single().manifestId)
    }

    @Test fun acceptsRootAppKeyWithoutTreatingItAsADownloadableDepot() {
        val parsed = HubcapLuaParser.parse(lua.replace("addappid(10)", "addappid(10, 1, '${"ab".repeat(32)}')"), 10)
        assertEquals(listOf(11), parsed.depots.map { it.depotId })
        assertEquals(key, parsed.depots.single().depotKeyHex)
    }

    @Test fun retainsRootAppAsDepotIfItHasAnExplicitManifest() {
        val parsed = HubcapLuaParser.parse("addappid(10, 1, '$key')\nsetManifestid(10, '100', 1000)", 10)
        assertEquals(listOf(10), parsed.depots.map { it.depotId })
    }

    @Test fun rejectsUnpinnedNonRootDepotAlongsideAValidDepot() = rejected {
        HubcapLuaParser.parse(lua + "\naddappid(12, 1, '$key')", 10)
    }

    @Test fun rejectsInvalidManifestSizes() {
        for (size in listOf("-1", "1.5", "1+2", "size", "nil", "'123'", "18446744073709551616")) {
            rejected { HubcapLuaParser.parse(lua.replace(", 0)", ", $size)"), 10) }
        }
    }

    @Test fun rejectsExtraManifestArguments() = rejected {
        HubcapLuaParser.parse(lua.replace(", 0)", ", 1, 2)"), 10)
    }

    @Test fun rejectsExecutableLua() = rejected { HubcapLuaParser.parse(lua + "\nos.execute('bad')", 10) }
    @Test fun rejectsMissingKey() = rejected { HubcapLuaParser.parse("addappid(10)\nsetManifestid(11,'100')", 10) }
    @Test fun rejectsMissingManifestPin() = rejected { HubcapLuaParser.parse("addappid(10)\naddappid(11,0,'$key')", 10) }
    @Test fun rejectsInvalidKey() = rejected { HubcapLuaParser.parse(lua.replace(key, "abcd"), 10) }
    @Test fun rejectsUnsignedOverflow() = rejected { HubcapLuaParser.parse(lua.replace("18446744073709551615", "18446744073709551616"), 10) }
    @Test fun rejectsDifferentRootApp() = rejected { HubcapLuaParser.parse(lua, 20) }
    @Test fun rejectsConflictingPins() = rejected { HubcapLuaParser.parse(lua + "\nsetManifestid(11,'100')", 10) }
    @Test fun rejectsDeclarationInsideString() = rejected { HubcapLuaParser.parse("local x = [[$lua]]", 10) }

    @Test fun archiveReadsNestedFilesWithoutExtractingPaths() {
        val files = HubcapArchive.read(zip("bundle/10.lua" to lua.toByteArray(), "depotcache/11_1.manifest" to byteArrayOf(1)))
        assertEquals(2, files.size)
        assertArrayEquals(lua.toByteArray(), files["bundle/10.lua"])
    }
    @Test fun rejectsParentTraversal() = rejected { HubcapArchive.read(zip("../10.lua" to lua.toByteArray())) }
    @Test fun rejectsBackslashTraversal() = rejected { HubcapArchive.read(zip("..\\10.lua" to lua.toByteArray())) }
    @Test fun rejectsAbsolutePath() = rejected { HubcapArchive.read(zip("/10.lua" to lua.toByteArray())) }
    @Test fun rejectsHtml() = rejected { HubcapArchive.read("<!DOCTYPE html><html>challenge</html>".toByteArray()) }
    @Test fun rejectsEmptyArchive() = rejected { HubcapArchive.read(zip()) }
    @Test fun boundsDecompressedData() = rejected { HubcapArchive.read(zip("large.lua" to ByteArray(1025)), maxEntryBytes = 1024) }
    @Test fun boundsEntryCount() = rejected { HubcapArchive.read(zip("a" to byteArrayOf(1), "b" to byteArrayOf(2)), maxEntries = 1) }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected invalid bundle to be rejected") } catch (_: HubcapException) { }
    }
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
        return output.toByteArray()
    }
}
