package app.gamenative.ex

import androidx.test.platform.app.InstrumentationRegistry
import com.winlator.core.GPUHelper
import org.junit.Assert.*
import org.junit.Test

/** Calls the packaged JNI implementation, including on emulator Vulkan drivers. */
class GpuProbeTest {
    private val requireVulkan get() = InstrumentationRegistry.getArguments().getString("requireVulkan") == "true"

    @Test fun apiVersionProbeHandlesTheCurrentDevice() {
        val version = GPUHelper.vkGetApiVersion()
        assertTrue("Unavailable Vulkan must return zero, not crash", version >= 0)
        if (requireVulkan) assertTrue("Configured VM exposes Vulkan", version >= GPUHelper.vkMakeVersion(1, 0, 0))
    }

    @Test fun extensionProbeHandlesTheCurrentDevice() {
        val extensions = GPUHelper.vkGetDeviceExtensions()
        assertNotNull(extensions)
        assertTrue(extensions.all { it.isNotBlank() })
        if (requireVulkan) assertTrue("Configured VM exposes Vulkan extensions", extensions.isNotEmpty())
    }
}
