package dev.clavent.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The user paused Clavent (D.14): every phone tool call waits here, before policy, until Resume (true) or Stop (false).
 * One global state for chats and tasks. A pause left alone for [maxPauseMs] stops by itself and calls [onExpire] once,
 * so a forgotten pause never leaves work hanging. Pausing again while paused keeps the first deadline.
 */
class PauseGate(
    private val maxPauseMs: Long = MAX_PAUSE_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private class Hold(val released: CompletableDeferred<Boolean>, var timer: Job? = null)

    private var hold: Hold? = null
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused

    /** The app stops every chat and the running task here (the pause ran out). */
    @Volatile var onExpire: () -> Unit = {}

    @Synchronized
    fun pause() {
        if (hold != null) return
        val h = Hold(CompletableDeferred())
        hold = h
        _paused.value = true
        h.timer =
            scope.launch {
                delay(maxPauseMs)
                release(h, false, expired = true)
            }
    }

    fun resume() {
        current()?.let { release(it, true) }
    }

    fun stop() {
        current()?.let { release(it, false) }
    }

    /** True at once when open; otherwise waits for Resume (true) or Stop / expiry (false). */
    suspend fun await(): Boolean = current()?.released?.await() ?: true

    @Synchronized private fun current(): Hold? = hold

    /**
     * Ends [h] if it is still the current hold; false when someone else already ended it.
     * [expired] runs onExpire before the waiters are released.
     */
    @Synchronized
    private fun release(
        h: Hold,
        allow: Boolean,
        expired: Boolean = false,
    ): Boolean {
        if (hold !== h) return false
        hold = null
        _paused.value = false
        // The expiry timer may be the caller: cancelling itself is safe, onExpire runs without suspending.
        h.timer?.cancel()
        // Expiry stops the app's work first, so a waiter released with false never runs ahead of the stop.
        if (expired) runCatching { onExpire() }
        h.released.complete(allow)
        return true
    }

    companion object {
        const val MAX_PAUSE_MS = 600_000L

        /** The app's one gate (McpHandler and the UI share it). */
        val shared = PauseGate()
    }
}
