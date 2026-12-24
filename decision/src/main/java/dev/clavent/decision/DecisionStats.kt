package dev.clavent.decision

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How the decision model has been doing since the app started: counts, average answer time, the last few calls. Only the
 * kind, outcome and duration are kept — never the screen text, the message or the answer.
 */
class DecisionStats(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Kind { SCREEN, TAP, PROACTIVE, TURN, PROBE, PREVIEW }

    enum class Outcome { ANSWERED, TIMEOUT, FAILED }

    data class Entry(val kind: Kind, val outcome: Outcome, val ms: Long, val at: Long)

    data class Snapshot(
        val total: Int = 0,
        val answered: Int = 0,
        val timeouts: Int = 0,
        val failed: Int = 0,
        val avgMs: Long? = null,
        /** Chat-only turns the model itself sent back with the needs-tools marker (counted outside [total]). */
        val chatOnlyOverridden: Int = 0,
        /** Newest first, at most [KEEP]. */
        val last: List<Entry> = emptyList(),
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state
    private var answeredMs = 0L

    @Synchronized
    fun record(
        kind: Kind,
        outcome: Outcome,
        ms: Long,
    ) {
        val s = _state.value
        val answered = s.answered + if (outcome == Outcome.ANSWERED) 1 else 0
        if (outcome == Outcome.ANSWERED) answeredMs += ms
        _state.value =
            Snapshot(
                total = s.total + 1,
                answered = answered,
                timeouts = s.timeouts + if (outcome == Outcome.TIMEOUT) 1 else 0,
                failed = s.failed + if (outcome == Outcome.FAILED) 1 else 0,
                avgMs = if (answered > 0) answeredMs / answered else null,
                chatOnlyOverridden = s.chatOnlyOverridden,
                last = (listOf(Entry(kind, outcome, ms, clock())) + s.last).take(KEEP),
            )
    }

    /** One chat-only escape: the model asked for its tools back and the message ran again in full. Not a model call. */
    @Synchronized
    fun recordChatOnlyOverridden() {
        val s = _state.value
        _state.value = s.copy(chatOnlyOverridden = s.chatOnlyOverridden + 1)
    }

    companion object {
        const val KEEP = 5
    }
}
