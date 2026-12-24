package dev.clavent.live

import java.util.concurrent.atomic.AtomicReference

/** The one live talk of the app, so "Hepsini durdur" can end it (ADR-0105). */
object LiveDesk {
    private val current = AtomicReference<LiveSession?>()

    /** The last finished talk, for its summary page. In memory only: what was said is not kept. */
    @Volatile var last: LiveSummary? = null

    /** A talk has the microphone now. */
    val live: Boolean get() = current.get()?.view?.value?.phase == LivePhase.LIVE

    /** Makes [session] the current one and starts it; a talk that is still open ends first. */
    fun open(session: LiveSession) {
        current.getAndSet(session)?.end(LiveEnd.STOPPED)
        session.start()
    }

    fun stop() {
        current.getAndSet(null)?.end(LiveEnd.STOPPED)
    }
}
