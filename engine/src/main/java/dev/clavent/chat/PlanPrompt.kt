package dev.clavent.chat

import dev.clavent.engine.QuestionAnswer
import dev.clavent.engine.UserQuestion

/** E13 (spec 2026-11-29-dsh-cards-design §2): plan mode through the engine's own `/plan` command and review question. */
object PlanPrompt {
    const val REVIEW_KIND = "plan-review"

    /** What an armed message begins with, and what leaves plan mode. Neither is shown to the user. */
    const val ON = "/plan "
    const val OFF = "/plan off"

    /** From this length on a message reads like a bigger job, and the chat offers to plan it first. */
    const val BIG = 240

    /** An armed send enters plan mode: `/plan <text>`. Blank text and other slash commands go as they are. */
    fun wrap(
        text: String,
        armed: Boolean,
    ): String = if (armed && text.isNotBlank() && !text.trimStart().startsWith("/")) "$ON$text" else text

    /** Approve carries the plan only when the user changed it; keep planning carries the note. */
    fun review(
        q: UserQuestion,
        approve: Boolean,
        note: String,
        edited: String = "",
    ): QuestionAnswer {
        val approveLabel = q.approve ?: q.options.firstOrNull()?.label.orEmpty()
        if (approve) return QuestionAnswer(q.id, listOf(approveLabel), edited.trim().ifEmpty { null }.takeIf { it != q.detail?.trim() })
        val keep = q.options.firstOrNull { it.label != approveLabel }?.label
        return QuestionAnswer(q.id, listOfNotNull(keep), note.trim().ifEmpty { null })
    }
}
