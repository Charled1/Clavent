package dev.clavent.unlock

import android.os.SystemClock

enum class Relock { NOT_OURS, USER_ACTIVE, LOCK }

/**
 * Decides whether to lock the phone again after Clavent unlocked it (ADR-0042): only when Clavent opened it and nobody
 * touched the screen in the last [USER_WINDOW_MS]. Accessibility events within [AGENT_WINDOW_MS] of Clavent's own action
 * (or its unlock) are Clavent's echo, not the user.
 */
class RelockWatcher(private val now: () -> Long) {
    @Volatile var ours: Boolean = false
        private set

    @Volatile private var lastAgent = Long.MIN_VALUE / 2

    @Volatile private var lastUser = Long.MIN_VALUE / 2

    fun unlockedByUs() {
        ours = true
        lastAgent = now()
        lastUser = Long.MIN_VALUE / 2
    }

    fun agentAction() {
        lastAgent = now()
    }

    fun userInput() {
        val t = now()
        if (t - lastAgent > AGENT_WINDOW_MS) lastUser = t
    }

    fun screenOff() {
        ours = false
    }

    fun decide(): Relock {
        if (!ours) return Relock.NOT_OURS
        ours = false
        return if (now() - lastUser <= USER_WINDOW_MS) Relock.USER_ACTIVE else Relock.LOCK
    }

    companion object {
        const val AGENT_WINDOW_MS = 2_000L
        const val USER_WINDOW_MS = 30_000L
        val shared = RelockWatcher { SystemClock.elapsedRealtime() }
    }
}
