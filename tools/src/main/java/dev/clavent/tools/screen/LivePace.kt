package dev.clavent.tools.screen

/** How soon the live preview draws again after the agent's screen changed (user 2026-12-22: a series must be watchable). */
object LivePace {
    /** Four frames a second at most; a still screen is only looked at every [IDLE_MS]. */
    const val GAP_MS = 250L
    const val IDLE_MS = 1_500L

    /** The app reports a change before it has painted it. */
    const val PAINT_MS = 60L

    fun wait(sinceFrame: Long): Long = (GAP_MS - sinceFrame.coerceAtLeast(0)).coerceAtLeast(PAINT_MS)
}
