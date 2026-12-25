package dev.clavent.ui

/**
 * What the composer's one button does. Nothing written: it listens. Something written: it sends; during a run the words go
 * to the running task (the engine takes them at the next step) and a long press stops the task first (Gece tasarımı A).
 */
enum class SendSlot {
    MIC,
    SEND,
    STEER,
    ;

    companion object {
        fun of(
            busy: Boolean,
            hasDraft: Boolean,
        ): SendSlot =
            when {
                !hasDraft -> MIC
                busy -> STEER
                else -> SEND
            }
    }
}
