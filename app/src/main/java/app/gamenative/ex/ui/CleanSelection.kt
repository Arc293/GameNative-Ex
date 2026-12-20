package app.gamenative.ex.ui

/** Manual, platform-neutral depot selection. Discovery always starts with an empty selection. */
internal data class CleanSelection(val ids: Set<Int> = emptySet()) {
    fun toggle(id: Int, available: Boolean): CleanSelection = when {
        !available -> this
        id in ids -> copy(ids = ids - id)
        else -> copy(ids = ids + id)
    }
}
