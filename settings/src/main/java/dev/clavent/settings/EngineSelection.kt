package dev.clavent.settings

/** Pure one-time migration from the old Claude/OpenCode default to embedded dsh. */
data class EngineSelection(
    val engine: String,
    val migrated: Boolean,
    val changed: Boolean,
) {
    companion object {
        fun initial(
            stored: String?,
            migrated: Boolean,
        ): EngineSelection =
            when {
                stored == AppSettings.ENGINE_DSH -> EngineSelection(AppSettings.ENGINE_DSH, true, !migrated)
                else -> EngineSelection(AppSettings.ENGINE_DSH, true, true)
            }
    }
}
