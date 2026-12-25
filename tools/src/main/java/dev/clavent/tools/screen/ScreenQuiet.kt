package dev.clavent.tools.screen

/** When an action's effect can be read (ADR-0097): the screen has been quiet long enough, or the limit passed. */
object ScreenQuiet {
    /** One accessibility event, as far as quiet is concerned. */
    data class Event(
        val packageName: String?,
        /** A window opened, closed or changed; else something inside one did. */
        val window: Boolean,
        /** A notification or a spoken announcement: it tells of something, the screen did not move. */
        val news: Boolean = false,
    )

    /**
     * Whether [event] means that the app being worked on still moves. What the status bar and our own bubble draw does
     * not: they kept nearly every wait running to its limit (3.3 s for each app_open, 2026-12-25).
     */
    fun counts(
        event: Event,
        /** Our own package and whether our app itself is in front. */
        own: String,
        ownInFront: Boolean,
    ): Boolean =
        when {
            event.news -> false
            event.window -> true
            event.packageName == own -> ownInFront
            else -> event.packageName != SYSTEM_UI
        }

    private const val SYSTEM_UI = "com.android.systemui"

    /** How long to wait before looking again; 0 when the screen may be read now. */
    fun wait(
        now: Long,
        startedAt: Long,
        lastEventAt: Long,
        quietMs: Long,
        maxMs: Long,
    ): Long {
        val untilQuiet = lastEventAt + quietMs - now
        val untilLimit = startedAt + maxMs - now
        return minOf(untilQuiet, untilLimit).coerceAtLeast(0)
    }
}
