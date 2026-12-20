package app.gamenative.ex.hubcap

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Check length fields before JavaSteam allocates protobuf section buffers. */
internal object HubcapManifestFrame {
    fun validate(bytes: ByteArray) {
        if (bytes.size < 28 || bytes.size > 32 * 1024 * 1024) invalid()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val sections = mutableSetOf<Int>()
        while (buffer.remaining() >= 4) {
            val magic = buffer.int
            if (magic == 0x32C415AB) {
                if (buffer.hasRemaining() || sections != setOf(0x71F617D0, 0x1F4812BE, 0x1B81B817)) invalid()
                return
            }
            if (magic !in setOf(0x71F617D0, 0x1F4812BE, 0x1B81B817) || !sections.add(magic) || buffer.remaining() < 4) invalid()
            val length = buffer.int
            if (length < 0 || length > buffer.remaining()) invalid()
            buffer.position(buffer.position() + length)
        }
        invalid()
    }
    private fun invalid(): Nothing = throw HubcapException("Invalid or unsupported Steam depot manifest")
}
