package dev.clavent.chat

/**
 * Per-chat turn identity and busy ownership (G1/D1).
 *
 * Each send begins a uniquely numbered turn; only the current turn owns the busy
 * state. A user stop marks the current turn stopped but does not forget it: its
 * late completion (the stream's Done / engine failure) still finishes that turn
 * first, without clearing a newer turn that already started. All transitions are
 * synchronized; the sets stay tiny (one entry per stopped-but-unfinished turn).
 */
// Public since the :chat extraction (G2/A1): ChatSession in :app owns turns through it.
class TurnGate {
    private var nextId = 0L
    private var currentId = 0L
    private val stoppedIds = linkedSetOf<Long>()

    /** Begins a new turn and returns its identity. */
    @Synchronized
    fun begin(): Long {
        val id = ++nextId
        currentId = id
        return id
    }

    @Synchronized
    fun current(): Long = currentId

    @Synchronized
    fun isActive(): Boolean = currentId != 0L

    @Synchronized
    fun isCurrent(id: Long): Boolean = id != 0L && id == currentId

    /**
     * User stop: the current turn becomes stopped-pending (its late completion still
     * finishes it via [completeFromEvent] / [finish]). Null when no turn is active.
     */
    @Synchronized
    fun stopCurrent(): Long? {
        if (currentId == 0L) return null
        val id = currentId
        stoppedIds.add(id)
        currentId = 0L
        return id
    }

    @Synchronized
    fun wasStopped(id: Long): Boolean = id in stoppedIds

    /** Oldest stopped-but-unfinished turn, or null. */
    @Synchronized
    fun peekStopped(): Long? = stoppedIds.firstOrNull()

    /**
     * Event-driven completion (stream Done, engine failure): finishes the oldest
     * stopped turn when one is pending, otherwise the current turn. Returns the
     * completed turn id, or null when no turn is outstanding.
     */
    @Synchronized
    fun completeFromEvent(): Long? {
        val id = stoppedIds.firstOrNull() ?: currentId.takeIf { it != 0L } ?: return null
        stoppedIds.remove(id)
        if (currentId == id) currentId = 0L
        return id
    }

    /**
     * Completion attributed to a specific turn (send-path failures). Removes any
     * stopped mark; returns true when no turn remains active afterwards.
     */
    @Synchronized
    fun finish(id: Long): Boolean {
        stoppedIds.remove(id)
        if (currentId == id) currentId = 0L
        return currentId == 0L
    }

    /** Forgets every turn (the chat's process is closing anyway). */
    @Synchronized
    fun close() {
        currentId = 0L
        stoppedIds.clear()
    }
}
