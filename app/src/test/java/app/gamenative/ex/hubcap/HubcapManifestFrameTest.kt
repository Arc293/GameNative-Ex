package app.gamenative.ex.hubcap

import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class HubcapManifestFrameTest {
    @Test fun acceptsCompleteBoundedProtobufSections() { HubcapManifestFrame.validate(frame()) }
    @Test fun rejectsTruncatedSection() = rejected { HubcapManifestFrame.validate(frame().copyOf(10)) }
    @Test fun rejectsHugeDeclaredSectionBeforeAllocation() = rejected { HubcapManifestFrame.validate(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(0x71F617D0).putInt(Int.MAX_VALUE).array()) }
    @Test fun rejectsMissingMetadata() = rejected { HubcapManifestFrame.validate(frame(metadata = false)) }
    @Test fun rejectsTrailingBytes() = rejected { HubcapManifestFrame.validate(frame() + byteArrayOf(1)) }
    @Test fun rejectsHtmlDisguisedAsManifest() = rejected { HubcapManifestFrame.validate("<html>bad</html>".toByteArray()) }
    private fun frame(metadata: Boolean = true): ByteArray {
        val magic = mutableListOf(0x71F617D0).apply { if (metadata) add(0x1F4812BE); add(0x1B81B817) }
        return ByteBuffer.allocate(magic.size * 8 + 4).order(ByteOrder.LITTLE_ENDIAN).apply { magic.forEach { putInt(it); putInt(0) }; putInt(0x32C415AB) }.array()
    }
    private fun rejected(block: () -> Unit) { try { block(); fail("Expected invalid manifest rejection") } catch (_: HubcapException) { } }
}
