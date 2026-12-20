package app.gamenative.ex.tools

import java.util.Locale

/** Receives only paths from journal operations whose deployed files still match. */
internal object ManualDllOverrides {
    private val proxies = setOf("version", "winmm", "winhttp", "dinput8", "dsound", "dxgi", "d3d9", "d3d11",
        "xinput1_3", "xinput1_4", "xinput9_1_0", "dbghelp", "wininet", "iphlpapi", "msacm32", "d3dcompiler_47")

    fun merge(existing: String, deployedPaths: List<String>): String {
        val native = deployedPaths.map { it.substringAfterLast('/').lowercase(Locale.ROOT) }
            .filter { it.endsWith(".dll") }.map { it.removeSuffix(".dll") }.filter { it in proxies }.distinct().sorted()
        if (native.isEmpty()) return existing
        val preserved = existing.split(';').mapNotNull { rule ->
            if ('=' !in rule) return@mapNotNull rule.takeIf { it.isNotBlank() }
            val names = rule.substringBefore('=').split(',').filter {
                it.trim().lowercase(Locale.ROOT).removePrefix("*").removeSuffix(".dll") !in native
            }
            if (names.isEmpty()) null else names.joinToString(",") + "=" + rule.substringAfter('=')
        }
        return (preserved + native.map { "$it=n,b" }).joinToString(";")
    }
}
