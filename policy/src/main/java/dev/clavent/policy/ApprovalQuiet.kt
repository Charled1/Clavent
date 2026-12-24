package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook

/**
 * Tasarım turu 5: after "Bu sohbette 10 dk tekrar sorma" message and screen approvals are answered yes for ten minutes.
 * Money, lock, system and other kinds always ask; hardline is checked before any approval and is never affected.
 * Switching to another chat ends the window.
 */
class ApprovalQuiet(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile private var until = 0L

    fun covers(kind: ApprovalKind): Boolean = ApprovalLook.quietable(kind) && clock() < until

    /** Milliseconds left in the window (0 when none): read-only, so a screen can show the countdown. */
    fun remainingMs(): Long = (until - clock()).coerceAtLeast(0L)

    fun start() {
        until = clock() + WINDOW_MS
    }

    fun clear() {
        until = 0L
    }

    companion object {
        const val WINDOW_MS = 10 * 60_000L
    }
}
