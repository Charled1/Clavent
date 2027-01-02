package dev.clavent.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A chat turn parked after an engine loss (P0-05, extracted from ChatRun): the parked
 * turn's state, its restore after the app process died mid-turn, and the Continue / Send again
 * actions. The host supplies the dsh run's park state and the turn bookkeeping the resume needs.
 */
internal class ChatParkedTurn(
    private val sink: Sink,
    private val store: TurnInFlightStore,
    private val dshChat: Boolean,
) {
    /** What the chat does around a parked turn: park/restore hooks and the resume bookkeeping. */
    interface Sink {
        /** Restores the parked turn kept by the dsh run; true when one was kept. */
        fun restoreParkedTurn(): Boolean

        /** Shows why the turn is parked again (the app closed mid-turn). */
        fun addInterruptedNotice()

        /** Finishes a parked turn's trace, outcome and busy state, in that order. */
        fun finishParkedTurn()

        /** Whether the dsh run currently holds a parked turn. */
        fun isParked(): Boolean

        /** Continues the kept turn (no new user row); true when it resumed. */
        fun continueTurn(): Boolean

        /** Delivers the kept message once more (never a duplicate row); true when it resumed. */
        fun resendTurn(): Boolean

        /** Begins the resumed turn's busy state; returns its turn id. */
        fun beginResumeTurn(): Long

        /** Marks the resumed turn's start (no activity yet, its own start time). */
        fun markTurnResumed()

        /** Opens the resumed turn's trace, claims the chat turn and watches its subagents. */
        fun startResumedTurn()

        /** Ends turn [myTurn]'s busy state (the resume did not take). */
        fun endTurnBusy(myTurn: Long)
    }

    private val _turn = MutableStateFlow<InterruptedTurn?>(null)

    /** The parked turn, or null when the chat has none to continue. */
    val turn: StateFlow<InterruptedTurn?> = _turn

    /** P0-05: the dsh run parked this turn; its busy/trace bookkeeping ends and the actions show. */
    fun park(sessionId: String?) {
        sink.finishParkedTurn()
        _turn.value = InterruptedTurn(sessionId)
    }

    /** No parked turn stands anymore (a turn finished, was sent or resumed). */
    fun clear() {
        _turn.value = null
    }

    /** Continue the parked turn (P0-05): resumes the kept turn without a new user row. */
    fun continueInterrupted() = resume { sink.continueTurn() }

    /** Send the parked turn again (P0-05): delivers the kept message once, never a duplicate row. */
    fun resendInterrupted() = resume { sink.resendTurn() }

    private fun resume(resumeTurn: () -> Boolean) {
        if (sink.isParked()) {
            val myTurn = sink.beginResumeTurn()
            if (resumeTurn()) {
                clear()
                sink.markTurnResumed()
                sink.startResumedTurn()
            } else {
                sink.endTurnBusy(myTurn)
            }
        } else {
            clear()
        }
    }

    /**
     * Item 28: this chat's turn was in flight when the app process died (its record was never
     * cleared). Park it again — the record stays until the turn actually ends, so dying again
     * before acting does not lose it a second time.
     */
    @Synchronized
    fun restore(id: String) {
        val restored = _turn.value == null && dshChat && store.find(id) != null && sink.restoreParkedTurn()
        if (restored) {
            _turn.value = InterruptedTurn(id)
            if ((store.find(id)?.deferredUntil ?: 0L) <= System.currentTimeMillis()) sink.addInterruptedNotice()
        }
    }
}
