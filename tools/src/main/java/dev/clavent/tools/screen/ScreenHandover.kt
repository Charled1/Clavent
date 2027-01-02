package dev.clavent.tools.screen

/** Epochs invalidate calls already waiting for approval, even across a quick take/return. */
class ScreenHandover {
    private var generation = 0L
    private var held = false
    private val refreshed = java.util.WeakHashMap<Any, Long>()

    @Synchronized fun take() {
        generation++
        held = true
        refreshed.clear()
    }

    @Synchronized fun resume() {
        generation++
        held = false
        refreshed.clear()
    }

    @Synchronized fun ticket() = generation

    @Synchronized fun permits(
        ticket: Long,
        owner: Any,
        read: Boolean,
    ) = !held && generation == ticket && (read || generation == 0L || refreshed[owner] == generation)

    @Synchronized fun observed(
        ticket: Long,
        owner: Any,
    ) {
        if (!held && ticket == generation) refreshed[owner] = generation
    }

    companion object {
        val shared = ScreenHandover()
    }
}
