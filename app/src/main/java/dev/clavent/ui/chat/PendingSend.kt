package dev.clavent.ui.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * A10: a next-step chip sends after [delayMs], so a stray tap can be undone; taps while one waits are ignored, so the same
 * request is never sent twice by accident.
 */
class PendingSend(
    private val scope: CoroutineScope,
    private val delayMs: Long,
    private val send: (String) -> Unit,
) {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending
    private var job: Job? = null

    fun tap(text: String): Boolean {
        if (_pending.value != null) return false
        _pending.value = text
        job =
            scope.launch {
                delay(delayMs)
                _pending.value = null
                job = null
                send(text)
            }
        return true
    }

    fun undo() {
        job?.cancel()
        job = null
        _pending.value = null
    }

    companion object {
        const val WAIT_MS = 2_500L
    }
}
