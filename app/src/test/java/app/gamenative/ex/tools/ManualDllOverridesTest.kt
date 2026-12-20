package app.gamenative.ex.tools

import org.junit.Assert.*
import org.junit.Test

class ManualDllOverridesTest {
    @Test fun wildcardAndDllSuffixRulesDoNotOverrideAppliedProxy() {
        assertEquals("foo=b;version=n,b", ManualDllOverrides.merge("*version.dll,foo=b;VERSION.DLL=b", listOf("version.dll")))
    }
    @Test fun importedProxyDllsLoadNativeWithoutDiscardingOtherOverrides() {
        assertEquals("d3d11=b;version=n,b;winmm=n,b", ManualDllOverrides.merge("d3d11=b", listOf("bin/version.dll", "WINMM.DLL")))
    }
    @Test fun conflictingGroupedOverridePreservesUnrelatedDlls() {
        assertEquals("foo=b;winmm=b;version=n,b", ManualDllOverrides.merge("version,foo=b;winmm=b", listOf("version.dll")))
    }
    @Test fun arbitraryGameDllsAndConfigFilesAreNotForcedNative() {
        assertEquals("d3d11=b", ManualDllOverrides.merge("d3d11=b", listOf("UnityPlayer.dll", "steam_settings/configs.app.ini")))
    }
    @Test fun mergeIsIdempotentAndCaseInsensitive() {
        val paths = listOf("Version.dll", "bin/version.dll")
        val first = ManualDllOverrides.merge("VERSION=b", paths)
        assertEquals("version=n,b", first)
        assertEquals(first, ManualDllOverrides.merge(first, paths))
    }
}
