package dev.clavent.automation

/**
 * One learning-memory suggestion from a task run, in the app's wire terms ([kind] is the memory
 * kind's wire name, [source] the stored origin tag "task:<id>"): the app turns it into its own
 * candidate record; :automation never sees the memory store itself.
 */
data class TaskMemorySuggestion(
    val kind: String,
    val text: String,
    val source: String,
    /** The app's own packed form of the whole suggestion (what it replaces, until when), passed through unread. */
    val payload: String = "",
)

/**
 * Learning memory's seam for background task runs (öğrenen hafıza görev turları), wired by the app
 * onto [TaskRunner.memoryHook]: recall rides into every task prompt, and a finished run may feed
 * the same extraction pipeline chat uses. Null (the default) means task runs learn nothing.
 */
interface TaskMemoryHook {
    /** The saved-memories block for [query] ("" when off or nothing relevant). */
    fun recall(query: String): String

    /** One finished run to learn from; implementations ignore failed/cancelled runs ([ok] false). */
    suspend fun afterRun(
        taskId: String,
        prompt: String,
        result: String,
        ok: Boolean,
    )
}
