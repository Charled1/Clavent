package dev.clavent.tools.screen

/**
 * Spec 2026-12-06 screen-changed notice: the user approved a tap or a send, but the screen changed while the card was
 * up, so nothing was done. Carried to the approval card area so the user sees why. [appLabel] is filled in by the
 * registry from [pkg].
 */
data class ScreenChange(
    val why: Why,
    val pkg: String?,
    val sending: Boolean,
    val appLabel: String? = null,
) {
    enum class Why { OTHER_APP, GONE, DIFFERENT }
}
