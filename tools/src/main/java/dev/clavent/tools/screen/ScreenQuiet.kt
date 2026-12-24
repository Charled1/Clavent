package dev.clavent.tools.screen

/** When an action's effect can be read (ADR-0097): the screen has been quiet long enough, or the limit passed. */
object ScreenQuiet {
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
