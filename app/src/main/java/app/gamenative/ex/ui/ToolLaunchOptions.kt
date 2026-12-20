package app.gamenative.ex.ui

internal data class ToolLaunchOptions(val arguments: String = "", val workingDirectory: String = "")

internal object ToolLaunchOptionsResolver {
    fun resolve(executable: String, configuredExecutable: String, configuredArguments: String,
        catalog: Map<String, ToolLaunchOptions>): ToolLaunchOptions {
        fun normalize(value: String) = value.replace('\\', '/').removePrefix("./")
        val selected = normalize(executable)
        val matching = catalog.entries.firstOrNull { normalize(it.key).equals(selected, true) }?.value ?: ToolLaunchOptions()
        val userArguments = configuredArguments.takeIf { normalize(configuredExecutable).equals(selected, true) }.orEmpty()
        return matching.copy(arguments = listOf(matching.arguments, userArguments).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" "))
    }
}
