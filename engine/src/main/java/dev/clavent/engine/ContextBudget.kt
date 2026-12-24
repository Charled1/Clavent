package dev.clavent.engine

/** DSH subtracts both the reply reservation and compaction headroom before checking live token pressure. */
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

        fun forModel(limits: ModelLimits?): ContextBudget {
            val window = limits?.context?.takeIf { it >= MIN_WINDOW } ?: AppLayerPatch.DEFAULT_CONTEXT_WINDOW
            val output = limits?.output?.takeIf { it > 0 } ?: AppLayerPatch.DEFAULT_MAX_TOKENS
            return ContextBudget(
                window,
                minOf(window / REPLY_SHARE, output, AppLayerPatch.DEFAULT_MAX_TOKENS),
                minOf((window / HEADROOM_SHARE).coerceAtLeast(1), AppLayerPatch.DEFAULT_MAX_TOKENS),
            )
        }
    }
}
