package dev.clavent.chat

import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The subagents of one chat's running turn (extracted from ChatSession.ChatRun): while a turn runs,
 * asks the engine every few seconds which subagents work and holds the cards/rows for the chat; a
 * user stop of one subagent goes through the same holder. The host supplies the scope, the busy
 * flag, the session/engine providers and the failure notice.
 */
internal class SubagentWatcher(
    private val scope: CoroutineScope,
    private val engine: () -> DshEngine?,
    private val sessionId: () -> String?,
    private val busy: StateFlow<Boolean>,
    /** Shows a notice for a string resource (the failed-stop line). */
    private val notice: (Int) -> Unit,
) {
    private val _cards = MutableStateFlow<List<SubagentCard>>(emptyList())
    val cards: StateFlow<List<SubagentCard>> = _cards
    private val _rows = MutableStateFlow<List<SubagentRow>>(emptyList())
    val rows: StateFlow<List<SubagentRow>> = _rows
    private val _stoppedIds = MutableStateFlow<Set<String>>(emptySet())
    val stoppedIds: StateFlow<Set<String>> = _stoppedIds

    /** Agent ids the user stopped this turn; guarded by itself (a concurrent set). */
    private val stoppedAgents = ConcurrentHashMap.newKeySet<String>()
    private var lastRows: List<SubagentRow> = emptyList()

    @Volatile private var poll: Job? = null

    /** While a dsh turn runs, asks the engine every few seconds which subagents work; the cards go with the turn. */
    fun watch() {
        if (poll?.isActive == true) return
        val eng = engine() ?: return
        poll =
            scope.launch {
                try {
                    while (busy.value) {
                        val id = sessionId()
                        if (id != null) {
                            runCatching { eng.client().subagentList(id) }.getOrNull()?.let { listed ->
                                lastRows = listed
                                _rows.value = listed
                                refreshCards()
                            }
                        }
                        delay(POLL_MS)
                    }
                } finally {
                    clearTurn()
                }
            }
    }

    /** The user stops one subagent of the turn; the main task goes on with its partial work. */
    fun stop(agentId: String) {
        val id = sessionId() ?: return
        val eng = engine() ?: return
        stoppedAgents += agentId
        _stoppedIds.value = stoppedAgents.toSet()
        refreshCards()
        scope.launch {
            val outcome = runCatching { eng.client().subagentStop(id, agentId) }
            val failure = outcome.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (failure != null) {
                DiagLog.error(TAG, "subagent stop failed", failure)
                stoppedAgents -= agentId
                _stoppedIds.value = stoppedAgents.toSet()
                refreshCards()
                notice(R.string.subagent_stop_failed)
            }
        }
    }

    private fun refreshCards() {
        _cards.value = SubagentCards.cards(lastRows, stoppedAgents)
    }

    /** The turn is over: every subagent card/row and the stopped set go with it. */
    private fun clearTurn() {
        stoppedAgents.clear()
        lastRows = emptyList()
        _cards.value = emptyList()
        _rows.value = emptyList()
        _stoppedIds.value = emptySet()
    }

    private companion object {
        const val TAG = "chat"
        const val POLL_MS = 3_000L
    }
}
