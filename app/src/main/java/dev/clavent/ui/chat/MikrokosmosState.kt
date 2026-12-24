package dev.clavent.ui.chat

/** Mikrokosmos modes (COMPOSE-SPEC §3): the map cycle, typing, working and waiting for approval. */
enum class MikrokosmosMode { IDLE, TYPING, WORKING, WAITING }

/** Pure state derivations for the map: which mode, which node is primary, which node is labelled. */
object MikrokosmosState {
    fun resolve(
        draft: String,
        busy: Boolean,
        waiting: Boolean,
    ): MikrokosmosMode =
        when {
            waiting -> MikrokosmosMode.WAITING
            busy -> MikrokosmosMode.WORKING
            draft.isNotBlank() -> MikrokosmosMode.TYPING
            else -> MikrokosmosMode.IDLE
        }

    /** The one lit node: the cycle pick when idle, the typed match while typing, the active app otherwise. */
    fun primary(
        mode: MikrokosmosMode,
        lit: Int,
        matched: Int,
        active: Int,
    ): Int =
        when (mode) {
            MikrokosmosMode.IDLE -> lit
            MikrokosmosMode.TYPING -> matched
            MikrokosmosMode.WORKING, MikrokosmosMode.WAITING -> active
        }

    /** Only the primary node is ever labelled; nobody is labelled while the intro bloom runs. */
    fun labelled(
        mode: MikrokosmosMode,
        lit: Int,
        matched: Int,
        active: Int,
        introRunning: Boolean,
    ): Int = if (introRunning) -1 else primary(mode, lit, matched, active)

    /** Breathing amplitude target: full in idle/working, calmed (then frozen) for typing/waiting. */
    fun motionTarget(mode: MikrokosmosMode): Float {
        val active = mode == MikrokosmosMode.IDLE || mode == MikrokosmosMode.WORKING
        return if (active) 1f else 0f
    }
}

/** Frame-rate and packet policy (COMPOSE-SPEC §5/§6): 30fps idle, 60fps in transitions, static when reduced. */
object MikrokosmosPolicy {
    const val INTRO_MS = 1200L
    const val CROSSFADE_MS = 400L
    const val CYCLE_MS = 3400L
    private const val IDLE_FRAME_MS = 33L
    private const val TRANSITION_FRAME_MS = 16L
    private const val PACKETS_IDLE = 14
    private const val PACKETS_WORKING = 24

    fun cycles(
        mode: MikrokosmosMode,
        reduceMotion: Boolean,
    ): Boolean = mode == MikrokosmosMode.IDLE && !reduceMotion

    fun introMs(reduceMotion: Boolean): Long = if (reduceMotion) 0L else INTRO_MS

    /** -1 means "no loop": one static frame, redrawn only on state changes (400ms crossfade). */
    fun frameIntervalMs(
        reduceMotion: Boolean,
        inTransition: Boolean,
    ): Long =
        if (reduceMotion) {
            -1L
        } else if (inTransition) {
            TRANSITION_FRAME_MS
        } else {
            IDLE_FRAME_MS
        }

    fun allowsPackets(
        mode: MikrokosmosMode,
        reduceMotion: Boolean,
        frozen: Boolean,
    ): Boolean = !reduceMotion && !frozen && (mode == MikrokosmosMode.IDLE || mode == MikrokosmosMode.WORKING)

    fun packetBudget(mode: MikrokosmosMode): Int =
        when (mode) {
            MikrokosmosMode.WORKING -> PACKETS_WORKING
            MikrokosmosMode.IDLE -> PACKETS_IDLE
            MikrokosmosMode.TYPING, MikrokosmosMode.WAITING -> 0
        }

    fun crossfadeMs(): Long = CROSSFADE_MS
}
