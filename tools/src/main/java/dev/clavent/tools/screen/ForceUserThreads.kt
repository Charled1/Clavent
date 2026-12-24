package dev.clavent.tools.screen

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Per-coroutine "act on the user's screen" forcing (G1/O-5), replacing the old process-global
 * flag: concurrent tool calls neither inherit it nor clear it for each other. The ThreadContextElement
 * installs the ThreadLocal value whenever the forced coroutine runs on a thread and restores the
 * previous one when it suspends or leaves, so [active] is true exactly inside the forced call.
 * Threads outside any forced coroutine (accessibility events, UI readers) see inactive.
 */
// Public since the :tools extraction (G2/A1): AgentScreen in :app drives it.
class ForceUserThreads {
    private val local = ThreadLocal<Boolean>()

    /** True only while the calling coroutine runs inside a block wrapped with [element]. */
    val active: Boolean get() = local.get() == true

    fun element(): ThreadContextElement<Boolean> = ForceUserElement(this)

    internal fun update(): Boolean {
        val previous = active
        local.set(true)
        return previous
    }

    internal fun restore(previous: Boolean) {
        local.set(previous)
    }

    private class ForceUserElement(
        private val threads: ForceUserThreads,
    ) : ThreadContextElement<Boolean> {
        override val key: CoroutineContext.Key<ForceUserElement> = Key

        override fun updateThreadContext(context: CoroutineContext): Boolean = threads.update()

        override fun restoreThreadContext(
            context: CoroutineContext,
            state: Boolean,
        ) = threads.restore(state)

        companion object Key : CoroutineContext.Key<ForceUserElement>
    }
}
