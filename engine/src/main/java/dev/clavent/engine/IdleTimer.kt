package dev.clavent.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shuts an idle engine down after [ms]: armed by every use while no chat is busy ([touch]) and when chats go idle
 * ([setBusy]); held while busy. A prewarm (a use with no busy change after it) arms it too (final review I3).
 */
class IdleTimer(
    private val scope: CoroutineScope,
    private val ms: Long,
    private val onIdle: suspend () -> Unit,
) {
    @Volatile private var busy = false
    private var job: Job? = null

    @Synchronized
    fun setBusy(busy: Boolean) {
        this.busy = busy
        touch()
    }

    /** The engine was just used: (re)start the wait unless a chat is busy. */
    @Synchronized
    fun touch() {
        job?.cancel()
        job =
            if (busy) {
                null
            } else {
                scope.launch {
                    delay(ms)
                    onIdle()
                }
            }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        job = null
    }
}
