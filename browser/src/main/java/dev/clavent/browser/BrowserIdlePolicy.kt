package dev.clavent.browser

/**
 * The controlled browser's self-finish safety net: an agent-opened page nobody has driven for
 * the configured idle limit finishes itself while it sits in the background (not on the user's
 * screen). A page the user opened, the page the user has taken over, a page on the user's
 * screen, and a page another turn is still driving all stay open. The activity supplies the
 * facts; this decides.
 */
object BrowserIdlePolicy {
    const val IDLE_LIMIT_MS = 120_000L
    const val MINUTE_MS = 60_000L

    /** What the activity knows about the page right now; [idleLimitMs] defaults to [IDLE_LIMIT_MS]. */
    data class IdleCheck(
        val agentOpened: Boolean,
        val pausedByUser: Boolean,
        val backgrounded: Boolean,
        val idleMs: Long,
        val otherTurnActive: Boolean,
        val idleLimitMs: Long = IDLE_LIMIT_MS,
    )

    fun shouldFinish(check: IdleCheck): Boolean =
        check.agentOpened && !check.pausedByUser && check.backgrounded &&
            check.idleMs >= check.idleLimitMs && !check.otherTurnActive
}
