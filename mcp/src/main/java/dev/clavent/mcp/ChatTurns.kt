package dev.clavent.mcp

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * The chat turns that own phone calls (audit C.11), one generation per chat. A new dsh turn and Stop each
 * move only their own chat to a new generation: a call or an approval card made under an older generation
 * of that chat is no longer the user's current request, while another chat running in the background keeps
 * its cards and calls. Steers stay in their turn. Tasks have their own grant (TaskCalls.Grant) and do not
 * use this.
 *
 * Generations stay globally monotonic, so a generation alone still identifies its chat (see [sessionFor]);
 * the per-chat map is what expiry and ownership key on. Listeners are notified per chat advance, outside
 * the lock, and registering one never replaces another (ApprovalCenter expires its own cards this way).
 */
@Suppress("TooManyFunctions") // Small views of one lock-protected map.
class ChatTurns {
    private val generation = AtomicLong(0)
    private val lock = Any()
    private val generationBySession = HashMap<String, Long>()
    private val sessionByGeneration = HashMap<Long, String>()
    private val listeners = CopyOnWriteArrayList<(String?, Long) -> Unit>()

    /** The chat session of the most recently begun or ended turn, for the unknown-result ledger fallback. */
    @Volatile var session: String? = null
        private set

    /** Adds a listener notified with the chat session and its new generation on every advance. */
    fun addListener(listener: (String?, Long) -> Unit) {
        listeners += listener
    }

    /**
     * Begins a turn of [sessionId] (the most recent chat when null): that chat alone moves to a new
     * generation and listeners are notified for that chat only, with the session key captured under the lock.
     */
    fun begin(sessionId: String?): Long {
        val (key, result) =
            synchronized(lock) {
                session = sessionId ?: session
                val capturedKey = sessionId ?: session
                capturedKey to allocateLocked(capturedKey)
            }
        notifyListeners(key, result)
        return result
    }

    /** Ends the turn of [sessionId] (the most recent chat when null): that chat alone moves on. */
    fun end(sessionId: String? = null): Long {
        val key = synchronized(lock) { sessionId ?: session }
        val result =
            synchronized(lock) {
                if (sessionId != null) session = sessionId
                allocateLocked(key)
            }
        notifyListeners(key, result)
        return result
    }

    /**
     * Moves [sessionId] alone to a new generation without making it the most recent chat: a live talk (ADR-0105)
     * runs beside the chats, and a chat's session-less calls must not be counted as the talk's.
     */
    fun advanceAside(sessionId: String): Long {
        val result = synchronized(lock) { allocateLocked(sessionId) }
        notifyListeners(sessionId, result)
        return result
    }

    /** The most recently allocated generation of any chat (legacy global view). */
    fun current(): Long = generation.get()

    /** The current generation of [sessionId], or the legacy global view for a session-less stamp. */
    fun current(sessionId: String?): Long =
        synchronized(lock) {
            sessionId?.let { generationBySession[it] } ?: generation.get()
        }

    fun isCurrent(generation: Long): Boolean {
        val owner = sessionFor(generation)
        return if (owner != null) isCurrent(owner, generation) else this.generation.get() == generation
    }

    fun isCurrent(
        sessionId: String?,
        generation: Long,
    ): Boolean =
        if (sessionId == null) {
            isCurrent(generation)
        } else {
            synchronized(lock) { generationBySession[sessionId] == generation }
        }

    /** The chat a generation was allocated to, or null for a generation this registry never issued. */
    fun sessionFor(generation: Long): String? = synchronized(lock) { sessionByGeneration[generation] }

    private fun allocateLocked(key: String?): Long {
        val next = generation.incrementAndGet()
        if (key != null) {
            generationBySession[key] = next
            sessionByGeneration[next] = key
        }
        return next
    }

    private fun notifyListeners(
        sessionId: String?,
        generation: Long,
    ) {
        listeners.forEach { it(sessionId, generation) }
    }

    companion object {
        val shared = ChatTurns()
    }
}
