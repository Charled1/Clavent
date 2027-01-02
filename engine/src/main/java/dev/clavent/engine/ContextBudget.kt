package dev.clavent.engine

/** A chat subtracts both the reply reservation and compaction headroom before checking live token pressure. */
data class ContextBudget private constructor(
    val window: Int,
    val reply: Int,
    val headroom: Int,
) {
    val summary: Int get() = minOf(reply, headroom)

    companion object {
        private const val REPLY_SHARE = 4
        private const val HEADROOM_SHARE = 8
        private const val MIN_WINDOW = 4
        const val DEFAULT_WINDOW = 131_072
        const val DEFAULT_REPLY = 16_384

        fun forModel(limits: ModelLimits?): ContextBudget {
            val window = limits?.context?.takeIf { it >= MIN_WINDOW } ?: DEFAULT_WINDOW
            val output = limits?.output?.takeIf { it > 0 } ?: DEFAULT_REPLY
            return ContextBudget(
                window,
                minOf(window / REPLY_SHARE, output, DEFAULT_REPLY),
                minOf((window / HEADROOM_SHARE).coerceAtLeast(1), DEFAULT_REPLY),
            )
        }
    }
}
