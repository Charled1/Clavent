package dev.clavent.quick

import androidx.annotation.StringRes
import dev.clavent.R
import dev.clavent.bubble.BubbleApprovalUi
import dev.clavent.bubble.BubbleStepUi
import dev.clavent.chat.ChatWork
import dev.clavent.chat.StepState
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.ToolStep
import dev.clavent.chat.TurnEnd
import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.Doing
import dev.clavent.policy.ApprovalCenter
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.NODE
import dev.clavent.ui.approvalSends
import dev.clavent.ui.approvalToolName
import dev.clavent.ui.approvalWords
import dev.clavent.ui.givenLabel

/** Resolves a string id with its arguments (Context.getString). */
internal typealias Words = (Int, Array<out Any>) -> String

private operator fun Words.get(
    @StringRes id: Int,
    vararg args: Any,
): String = this(id, args)

/** What the pill says. [broad]: thinking or "working on it", which gives way to an exact step and never the other way in a hurry. */
internal data class BubbleLine(
    val text: String,
    val kind: Kind,
    val broad: Boolean = false,
) {
    enum class Kind { THINKING, STEP, PAUSED }
}

/** One sentence for everything that runs now, made only from the app's own words; null while nothing runs. */
internal fun bubbleLine(
    work: ChatWork,
    doing: Doing?,
    paused: Boolean,
    words: Words,
    tool: (ToolStep) -> Doing = { AgentStatus.doing(it.name, it.args) },
): BubbleLine? {
    if (work.running == 0 && doing == null) return null
    val step = doing ?: work.tool?.let(tool)
    return when {
        paused -> BubbleLine(words[R.string.working_paused], BubbleLine.Kind.PAUSED)
        work.running > 1 -> BubbleLine(words[R.string.bubble_several, work.running], BubbleLine.Kind.STEP)
        step != null && step.label.isNotBlank() -> BubbleLine(step.label, BubbleLine.Kind.STEP, step.broad)
        else -> BubbleLine(words[R.string.bubble_now_thinking], BubbleLine.Kind.THINKING, broad = true)
    }
}

/** The header of the opened panel; the step itself stands in the list below it and is not said twice. */
internal fun bubbleHeader(
    work: ChatWork,
    waiting: Boolean,
    paused: Boolean,
    words: Words,
): String =
    when {
        waiting -> words[R.string.bubble_panel_held]
        paused -> words[R.string.working_paused]
        work.running > 1 -> words[R.string.bubble_several, work.running]
        else -> words[R.string.bubble_panel_working]
    }

/**
 * The panel's rows: the last things that worked out, each said once, and the [line] under way. Nothing is under way while
 * an answer is awaited or the agent is paused, so no row says so.
 */
internal fun bubbleRows(
    work: ChatWork,
    line: BubbleLine?,
    waiting: Boolean,
    say: (ToolStep, Boolean) -> String = { step, done -> AgentStatus.label(step.name, step.args, done) },
): List<BubbleStepUi> {
    val now = line?.takeIf { !waiting && it.kind != BubbleLine.Kind.PAUSED && work.running <= 1 }
    // The pill holds a sentence for a moment: a step that is still on show as running is not ticked off above it as well.
    val over = work.done.dropLastWhile { now != null && say(it, false) == now.text }
    val done = over.map { say(it, true) }.fold(emptyList<String>()) { said, next -> if (said.lastOrNull() == next) said else said + next }
    return done.takeLast(DONE_SHOWN).map {
        BubbleStepUi(it, StepState.DONE)
    } + listOfNotNull(now?.let { BubbleStepUi(it.text, StepState.ACTIVE) })
}

/**
 * Percent from the agent's own list of steps; null when it would say nothing: no list, a list of one, nothing done yet,
 * everything ticked off while the work goes on, or several tasks at once, whose lists do not add up.
 */
internal fun bubblePercent(
    steps: StreamEvent.Steps?,
    running: Int = 1,
): Int? = steps?.takeIf { running <= 1 && it.total >= 2 && it.done in 1 until it.total }?.let { (it.done * 100 + it.total / 2) / it.total }

@StringRes
internal fun turnEndText(end: TurnEnd): Int =
    when (end) {
        TurnEnd.DONE -> R.string.bubble_end_done
        TurnEnd.ANSWERED -> R.string.bubble_end_answered
        TurnEnd.CHECK -> R.string.bubble_end_check
        TurnEnd.FAILED -> R.string.bubble_end_failed
        TurnEnd.STOPPED -> R.string.bubble_end_stopped
    }

/** The question of the slim strip: what kind of thing is asked, without what would be typed, sent or paid. */
@StringRes
internal fun shortAsk(p: ApprovalCenter.Pending): Int {
    val name = approvalToolName(p.tool)
    val kind = ApprovalLook.kind(p.tool)
    return when {
        kind == ApprovalKind.MONEY -> R.string.bubble_ask_money
        approvalSends(p.tool, p.scope?.action) -> R.string.bubble_ask_send
        name == "screen_tap" -> R.string.bubble_ask_tap
        name == "screen_type" -> R.string.bubble_ask_type
        name == "screen_do" -> R.string.bubble_ask_series
        name == "app_open" -> R.string.bubble_ask_open
        kind == ApprovalKind.LOCK -> R.string.bubble_ask_lock
        kind == ApprovalKind.SYSTEM -> R.string.bubble_ask_command
        name.startsWith("calendar_") -> R.string.bubble_ask_calendar
        name.startsWith("file_") -> R.string.bubble_ask_files
        else -> R.string.bubble_ask_other
    }
}

/** The pending question in the same words as the app's own card: never a tool's id, never JSON. */
internal fun bubbleApproval(
    p: ApprovalCenter.Pending,
    words: Words,
): BubbleApprovalUi {
    // Money and lock need the fingerprint sheet (Tasarım 5): the bubble only opens the app for them,
    // never allows, and leaves the details to it.
    val inApp = ApprovalLook.needsBiometric(ApprovalLook.kind(p.tool))
    val said = approvalWords(p)
    val arg = said.arg
    val given =
        said.given.filterNot {
            it.first == NODE
        }.joinToString("\n") { (key, value) -> "${givenLabel(key)?.let { words[it] } ?: key}: $value" }
    return BubbleApprovalUi(
        id = p.id,
        title = said.title ?: if (arg == null) words[said.ask] else words[said.ask, arg],
        detail = if (inApp) "" else (said.outgoing ?: said.about ?: given).take(DETAIL_CHARS),
        allowInApp = inApp,
        options = p.options,
        short = words[shortAsk(p)],
    )
}

/**
 * Keeps the pill calm: a sentence stays long enough to be read, steps that came and went meanwhile are skipped, and a
 * short gap between two steps does not fall back to "thinking".
 */
internal class SteadyLine(
    private val clock: () -> Long,
) {
    var shown: BubbleLine? = null
        private set
    private var since = 0L
    private var next: BubbleLine? = null
    private var due = 0L

    fun offer(line: BubbleLine?) {
        val now = clock()
        val old = shown
        when {
            line == null || old == null || line.kind == BubbleLine.Kind.PAUSED || old.kind == BubbleLine.Kind.PAUSED -> put(line, now)
            line.text == old.text -> next = null
            line.text != next?.text -> {
                next = line
                due = maxOf(since + HOLD_MS, if (line.broad) now + SETTLE_MS else now)
            }
        }
        tick()
    }

    /** Shows the waiting sentence once its time has come; true when the pill changed. */
    fun tick(): Boolean {
        val line = next ?: return false
        val now = clock()
        if (now < due) return false
        put(line, now)
        return true
    }

    /** Milliseconds until [tick] has something to do; null while nothing waits. */
    fun waitMs(): Long? = next?.let { (due - clock()).coerceAtLeast(0L) }

    private fun put(
        line: BubbleLine?,
        now: Long,
    ) {
        shown = line
        since = now
        next = null
    }

    companion object {
        const val HOLD_MS = 1_200L
        const val SETTLE_MS = 1_500L
    }
}

private const val DONE_SHOWN = 2
private const val DETAIL_CHARS = 300
