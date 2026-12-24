package dev.clavent.memory

/** One finished exchange: the user's own words and the reply. */
data class LearnTurn(
    val user: String,
    val assistant: String,
)

/**
 * What one chat said since its last extraction. The model is still called at most once per four qualifying turns
 * ([ExtractionGate]), but it then reads all of them; an explicit "remember this", "I no longer…" or a correction of how
 * the assistant did something does not wait.
 */
class LearningTurns(private val gate: ExtractionGate = ExtractionGate()) {
    private val pending = ArrayDeque<LearnTurn>()

    /** Keeps [turn]; returns the batch to learn from when an extraction is due (then call [finished]). */
    @Synchronized
    fun add(turn: LearnTurn): List<LearnTurn>? {
        val words = LearningMemoryAuto.stripUntrusted(turn.user)
        val size = memoryTokens(words).size
        if (size < MIN_TOKENS || turn.assistant.isBlank()) return null
        pending += turn
        while (pending.size > MAX_PENDING) pending.removeFirst()
        val urgent = size > MIN_TOKENS && SIGNAL.containsMatchIn(VaultStore.fold(words))
        val due = (urgent || LearningMemoryAuto.shouldExtract(turn.user, turn.assistant)) && gate.tryEnter(urgent)
        return if (due) pending.toList().also { pending.clear() } else null
    }

    /** The extraction of [batch] ended; a failed one is read again with the next batch. */
    @Synchronized
    fun finished(
        batch: List<LearnTurn>,
        ok: Boolean,
    ) {
        gate.exit()
        if (!ok) {
            batch.asReversed().forEach(pending::addFirst)
            while (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    private companion object {
        const val MIN_TOKENS = 2
        const val MAX_PENDING = 8

        /** Folded phrases of a lasting change or a correction; "hatırlat" (a reminder) is not one. */
        val SIGNAL =
            Regex(
                "\\b(hatirla(?!t)|unutma\\b|aklinda (tut|olsun)|bundan (sonra|boyle)|artik\\b|remember (that|this)|" +
                    "from now on|no longer|keep in mind|" +
                    "bir daha (\\w+ ){0,3}\\w+(ma|me|mayin|meyin)\\b|(bir dahaki|gelecek|sonraki) sefer|" +
                    "(oyle|boyle) (degil|yapma)|(demistim|soylemistim)\\b|yanlis yaptin|" +
                    "next time|i (already )?told you|not like that)",
            )
    }
}
