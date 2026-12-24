package dev.clavent.unlock

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Locks the phone again once Clavent's work is over (ADR-0042): when [busy] stays false for [idleMs] after Clavent
 * unlocked it and nobody used the screen meanwhile ([RelockWatcher]). [lock] returns the method used, or null.
 */
class RelockDriver(
    private val watcher: RelockWatcher,
    private val lock: suspend () -> String?,
    private val audit: (String) -> Unit,
    private val idleMs: Long = IDLE_MS,
) {
    suspend fun run(busy: Flow<Boolean>) {
        busy.distinctUntilChanged().collectLatest { working ->
            if (working || !watcher.ours) return@collectLatest
            delay(idleMs)
            when (watcher.decide()) {
                Relock.NOT_OURS -> Unit
                Relock.USER_ACTIVE -> audit("screen_relock skipped user_active")
                Relock.LOCK -> audit(lock()?.let { "screen_relock ok method=$it" } ?: "screen_relock failed")
            }
        }
    }

    companion object {
        const val IDLE_MS = 5_000L
    }
}
