package dev.clavent.chat

import dev.clavent.engine.QuestionAnswer
import dev.clavent.engine.UserQuestion

/** E13 (spec 2026-11-29-dsh-cards-design §2): plan mode through the engine's own `/plan` command and review question. */
object PlanPrompt {
    const val REVIEW_KIND = "plan-review"

    /** An armed send enters plan mode: `/plan <text>`. Blank text and other slash commands go as they are. */
    fun wrap(
        text: String,
        armed: Boolean,
    ): String = if (armed && text.isNotBlank() && !text.trimStart().startsWith("/")) "/plan $text" else text

    /** Approve sends the approve label alone (the engine treats any note as feedback); keep planning carries the note. */
    fun review(
        q: UserQuestion,
        approve: Boolean,
        note: String,
    ): QuestionAnswer {
        val approveLabel = q.approve ?: q.options.firstOrNull()?.label.orEmpty()
        if (approve) return QuestionAnswer(q.id, listOf(approveLabel), null)
        val keep = q.options.firstOrNull { it.label != approveLabel }?.label
        return QuestionAnswer(q.id, listOfNotNull(keep), note.trim().ifEmpty { null })
    }
}
