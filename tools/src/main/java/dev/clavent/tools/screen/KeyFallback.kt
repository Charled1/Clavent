package dev.clavent.tools.screen

import dev.clavent.mcp.Effect

/**
 * Orion t7: the accessibility Back (performGlobalAction) did nothing on Orion's own sub-screens, while a real key event
 * through Shizuku (`input keyevent 4`) went back. A key that changed nothing is sent once more as a key event.
 * Orion t10 A2: on a slow Compose screen the first Back did work, only after the read; the second key then left Settings
 * altogether. So the screen is looked at once more, and a change that showed up late means no second key.
 */
object KeyFallback {
    val CODES = mapOf("back" to 4, "home" to 3, "recents" to 187)

    /** How long the second look waits for a late change before the key event is sent. */
    const val LATE_QUIET_MS = 500L
    const val LATE_MAX_MS = 1500L

    fun retryCode(
        key: String,
        effect: Effect,
        shizukuReady: Boolean,
        changedLate: Boolean = false,
    ): Int? = CODES[key]?.takeIf { effect == Effect.NO_CHANGE && shizukuReady && !changedLate }
}
