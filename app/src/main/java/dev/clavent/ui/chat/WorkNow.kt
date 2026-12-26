package dev.clavent.ui.chat

import dev.clavent.chat.ChatItem
import dev.clavent.chat.JobInfo
import dev.clavent.chat.Receipt
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.receipt

internal enum class WorkMark { DONE, UNSURE, FAILED, NOW, NEXT }

/** One line of the running job: the agent's own plan line ([text]) or a tool call as a sentence ([voice]). */
internal data class WorkLine(
    val mark: WorkMark,
    val text: String? = null,
    val voice: Voice? = null,
    val times: Int = 1,
)

/** What the headline says: a step under way, the user's answer being waited for, or thinking between two steps. */
internal sealed interface WorkHead {
    data class Doing(val voice: Voice) : WorkHead

    data object Waiting : WorkHead

    data object Thinking : WorkHead
}

internal data class WorkNow(
    val head: WorkHead,
    /** Lines folded away above [lines]. */
    val earlier: Int,
    val lines: List<WorkLine>,
    /** Plan lines still ahead, not counting the one under way; null without a plan. */
    val left: Int?,
)

private const val DONE_SHOWN = 3
private const val NEXT_SHOWN = 3
private const val PLAIN_SHOWN = 4

private fun ChatItem.Tool.mark(): WorkMark =
    when {
        !done -> WorkMark.NOW
        receipt() == Receipt.FAILED -> WorkMark.FAILED
        receipt() == Receipt.UNKNOWN -> WorkMark.UNSURE
        else -> WorkMark.DONE
    }

/** The plan the agent wrote is shown as itself; writing it down is not a step. */
private fun ChatItem.Tool.isPlan() = name.substringAfterLast("__").lowercase().startsWith("todo")

/** The running job in words. With a plan the list is the plan; without one it is what was done so far. */
internal fun workNow(
    tools: List<ChatItem.Tool>,
    plan: List<Step>,
    waiting: Boolean,
): WorkNow {
    val real = tools.filterNot { it.isPlan() }
    val current = real.lastOrNull { !it.done }
    val head =
        when {
            waiting -> WorkHead.Waiting
            current != null -> WorkHead.Doing(StepVoice.of(current.name, current.summary))
            else -> WorkHead.Thinking
        }
    val open = plan.any { it.state != StepState.DONE }
    return if (open) planned(head, plan) else plain(head, real.filter { it.done })
}

private fun planned(
    head: WorkHead,
    plan: List<Step>,
): WorkNow {
    val done = plan.filter { it.state == StepState.DONE }
    val now = plan.filter { it.state == StepState.ACTIVE }
    val next = plan.filter { it.state == StepState.PENDING }
    val lines =
        done.takeLast(DONE_SHOWN).map { WorkLine(WorkMark.DONE, text = it.text) } +
            now.map { WorkLine(WorkMark.NOW, text = it.text) } +
            next.take(NEXT_SHOWN).map { WorkLine(WorkMark.NEXT, text = it.text) }
    return WorkNow(head, (done.size - DONE_SHOWN).coerceAtLeast(0), lines, next.size)
}

private fun plain(
    head: WorkHead,
    done: List<ChatItem.Tool>,
): WorkNow {
    val lines = workLines(done)
    return WorkNow(head, lines.dropLast(PLAIN_SHOWN).sumOf { it.times }, lines.takeLast(PLAIN_SHOWN), null)
}

/** What was done, the same thing in a row said once. */
internal fun workLines(tools: List<ChatItem.Tool>): List<WorkLine> =
    tools.filterNot { it.isPlan() }.fold(emptyList()) { lines, t ->
        val line = WorkLine(t.mark(), voice = StepVoice.of(t.name, t.summary))
        val last = lines.lastOrNull()
        if (last != null && last.mark == line.mark && last.voice == line.voice) lines.dropLast(1) + last.copy(times = last.times + 1) else lines + line
    }

/** How a finished job reads on its one line. */
internal enum class WorkEnd { FINE, SOME_FAILED, ALL_FAILED, UNSURE }

internal fun workEnd(
    tools: List<ChatItem.Tool>,
    jobs: List<JobInfo> = emptyList(),
): WorkEnd {
    val receipts = tools.map { it.receipt() }
    val failed = receipts.count { it == Receipt.FAILED }
    return when {
        failed > 0 && failed == tools.size -> WorkEnd.ALL_FAILED
        Receipt.UNKNOWN in receipts -> WorkEnd.UNSURE
        failed > 0 || jobs.any { it.status == "failed" } -> WorkEnd.SOME_FAILED
        else -> WorkEnd.FINE
    }
}
