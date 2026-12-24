package dev.clavent.goals

import dev.clavent.chat.ChatItem
import dev.clavent.engine.AgentLimits
import dev.clavent.exam.EXAM
import dev.clavent.exam.ExamRules
import dev.clavent.opportunity.LOOK
import dev.clavent.opportunity.OppWork
import dev.clavent.signal.Area
import dev.clavent.signal.Share

/** What passes between a goal and the chat, in both directions. */
object GoalTalk {
    /** The user wrote this in the chat; what a tool, a page or the agent said does not count. */
    fun said(
        items: List<ChatItem>,
        words: String,
    ): Boolean {
        val key = plain(words)
        return key.isNotEmpty() && items.any { it is ChatItem.User && key in plain(it.text) }
    }

    private fun plain(text: String) = text.trim().replace(Regex("\\s+"), " ").lowercase()

    /** Full approval answers cards and never a goal's question; the user may still not want to be asked then. */
    fun mayAsk(
        fullApproval: Boolean,
        askUnderFull: Boolean,
    ): Boolean = !fullApproval || askUnderFull

    /** A goal's turn, a look of the opportunity corner and a job of the exam get fewer steps than a task the user asked for, and never more than the user's own limit. */
    fun limits(
        taskId: String,
        user: AgentLimits,
    ): AgentLimits =
        when {
            taskId.startsWith(RUN) -> user.copy(stepLimit = minOf(user.stepLimit, TurnLimits.CALLS))
            taskId.startsWith(EXAM) -> user.copy(stepLimit = minOf(user.stepLimit, ExamRules.CALLS))
            taskId.startsWith(LOOK) -> user.copy(stepLimit = minOf(user.stepLimit, OppWork.CALLS))
            else -> user
        }

    /** Health follows its own switch, off until the user turns it on; the other areas follow what Proaktif may show the model. */
    fun tells(
        kind: MeterKind,
        share: (Area) -> Share,
        healthNumbers: Boolean,
    ): Boolean =
        when (val area = kind.area) {
            null -> true
            Area.HEALTH -> healthNumbers && share(area) != Share.OFF
            else -> share(area) == Share.MODEL
        }
}
