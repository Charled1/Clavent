package dev.clavent.ui

/**
 * What the composer's send spot shows. During a run a draft is not blocked: Send gives it to the running task (the engine
 * takes it at the next step) and a long press stops the task and sends it (Gece tasarımı A); an empty box keeps Stop.
 */
enum class SendSlot {
    SEND,
    STOP,
    STEER,
    ;

    companion object {
        fun of(
            busy: Boolean,
            hasDraft: Boolean,
        ): SendSlot =
            when {
                !busy -> SEND
                hasDraft -> STEER
                else -> STOP
            }
    }
}
