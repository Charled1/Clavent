package dev.clavent.memory

/**
 * Learning memory for background task runs (öğrenen hafıza görev turları): the same recall and
 * extraction pipeline as chat ([MemoryAuto] on the Hafif route), with task-run rules on top —
 * only successful, qualifying runs count, and their memories are tagged "task:<id>".
 *
 * The gate is this layer's own [ExtractionGate], not a chat's: each chat already owns a per-chat
 * gate (counting that chat's turns), while task runs are a separate stream with no chat to borrow
 * one from. Counting them here keeps the same "at most once per four qualifying turns" bound
 * without coupling background runs to whichever chat happens to be open. While auto-learn is off
 * the counter still advances (exactly like the chat path, which counts before [MemoryAuto] no-ops),
 * but nothing is recalled or extracted.
 */
class TaskMemoryAuto(
    private val auto: MemoryAuto,
    private val gate: ExtractionGate = ExtractionGate(),
) {
    /** The recall block for a task prompt ("" when off or nothing relevant); untrusted query text stripped. */
    fun recall(query: String): String = auto.recall(LearningMemoryAuto.stripUntrusted(query))

    /**
     * Post-run extraction for one finished task run. Failed or cancelled runs ([ok] false) and
     * runs whose prompt/output carries no learnable words of their own never count toward the
     * gate; a due run extracts through [MemoryAuto] (saved silently, or suggested via
     * [onSuggestion] when "save without asking" is off), tagged with this task's source.
     */
    suspend fun afterTaskRun(
        taskId: String,
        prompt: String,
        result: String,
        ok: Boolean,
        onSuggestion: (MemoryCandidate) -> Unit,
    ) {
        val due = ok && shouldExtractTaskRun(prompt, result) && gate.tryEnter()
        if (due) {
            try {
                auto.extract(prompt, result, source = taskSource(taskId), onSuggestion)
            } finally {
                gate.exit()
            }
        }
    }
}
