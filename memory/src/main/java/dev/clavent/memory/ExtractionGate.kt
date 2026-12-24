package dev.clavent.memory

/**
 * Per-chat extraction throttle (öğrenen hafıza): extraction may run at most once every
 * [LearningMemoryAuto.EXTRACT_EVERY_QUALIFYING_TURNS] qualifying turns, and never while a
 * previous extraction for the same chat is still in flight.
 */
class ExtractionGate {
    private var qualifyingTurns = 0
    private var inFlight = false

    /** Counts one qualifying turn; true when it may run extraction (and marks it running). [urgent] does not wait. */
    @Synchronized
    fun tryEnter(urgent: Boolean = false): Boolean {
        qualifyingTurns++
        val due = urgent || qualifyingTurns % LearningMemoryAuto.EXTRACT_EVERY_QUALIFYING_TURNS == 0
        return if (due && !inFlight) {
            inFlight = true
            true
        } else {
            false
        }
    }

    /** The running extraction finished (its candidates are saved or dropped). */
    @Synchronized
    fun exit() {
        inFlight = false
    }
}
