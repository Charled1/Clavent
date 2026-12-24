package dev.clavent.automation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Tasarım 5 · Ayarlar "Duraklat": tasks, triggers and proactive cards wait; the chat keeps working. Unlike the chat's
 * PauseGate (D.14) it holds no tool call and never runs out: it lasts until Sürdür, across restarts. Runs due meanwhile
 * stay QUEUED and start on resume.
 */
class BackgroundHold(
    load: () -> Long?,
    private val save: (Long?) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _since = MutableStateFlow(load())

    /** When the hold started, or null while open. */
    val since: StateFlow<Long?> = _since

    val held: Boolean get() = _since.value != null

    @Synchronized
    fun hold() {
        if (_since.value != null) return
        val now = clock()
        save(now)
        _since.value = now
    }

    @Synchronized
    fun release() {
        save(null)
        _since.value = null
    }

    /** Returns at once while open; otherwise when the user resumes. */
    suspend fun awaitOpen() {
        _since.first { it == null }
    }
}
