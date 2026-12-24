package dev.clavent.quick

import dev.clavent.bubble.BubbleSideDisplay
import dev.clavent.chat.TurnEnd
import dev.clavent.ui.screenContextPrefix
import dev.clavent.voice.VoiceError

// BubbleMood lives in :overlay (MascotPose.kt, G2/A1); same package, no import needed.

/** Priority when several are true: listening > waiting > working > ended > idle. */
internal fun bubbleMood(
    line: BubbleLine?,
    waiting: Boolean,
    listening: Boolean,
    end: TurnEnd?,
): BubbleMood =
    when {
        listening -> BubbleMood.LISTENING
        waiting -> BubbleMood.WAITING
        line != null ->
            when (line.kind) {
                BubbleLine.Kind.THINKING -> BubbleMood.THINKING
                BubbleLine.Kind.STEP -> BubbleMood.WORKING
                BubbleLine.Kind.PAUSED -> BubbleMood.IDLE
            }
        else ->
            when (end) {
                TurnEnd.DONE, TurnEnd.ANSWERED -> BubbleMood.DONE
                TurnEnd.CHECK -> BubbleMood.WAITING
                TurnEnd.FAILED -> BubbleMood.FAILED
                TurnEnd.STOPPED, null -> BubbleMood.IDLE
            }
    }

fun secondTapIsDouble(
    previousUpMs: Long?,
    thisUpMs: Long,
    windowMs: Long,
): Boolean = previousUpMs != null && thisUpMs - previousUpMs <= windowMs

enum class DoubleTapAction { SEND_SCREEN, OPEN_CARD }

/** "Look at this screen" needs an app behind the bubble and a free Clavent; otherwise a double tap is a plain tap. */
fun doubleTapAction(
    appLabel: String?,
    busy: Boolean,
): DoubleTapAction = if (appLabel != null && !busy) DoubleTapAction.SEND_SCREEN else DoubleTapAction.OPEN_CARD

enum class PressOutcome { SEND, TO_CARD, NOTHING, CANCEL_FOR_DRAG }

/**
 * How a hold-to-talk ends: a drag cancels it, silence sends nothing. While Clavent is [busy] the words go into the card's
 * composer instead, because the chat takes no new message mid-turn (the composer shows Stop then).
 */
fun pressOutcome(
    moved: Boolean,
    heard: String,
    busy: Boolean = false,
): PressOutcome =
    when {
        moved -> PressOutcome.CANCEL_FOR_DRAG
        heard.isBlank() -> PressOutcome.NOTHING
        busy -> PressOutcome.TO_CARD
        else -> PressOutcome.SEND
    }

fun pushToTalkMessage(
    appLabel: String?,
    heard: String,
): String = (appLabel?.let(::screenContextPrefix) ?: "") + heard.trim()

/** No microphone permission or no recogniser: open the card in voice mode, where permission can be asked. */
fun holdFallback(error: VoiceError): Boolean = error == VoiceError.PERMISSION || error == VoiceError.UNAVAILABLE

enum class CardAction { SUMMARIZE, TRANSLATE, OPEN_APP, HIDE }

/** Screen actions only make sense over another app while Clavent is free (today's menu rule). */
fun cardActions(
    appLabel: String?,
    busy: Boolean,
): List<CardAction> =
    if (appLabel != null && !busy) {
        listOf(CardAction.SUMMARIZE, CardAction.TRANSLATE, CardAction.OPEN_APP, CardAction.HIDE)
    } else {
        listOf(CardAction.OPEN_APP, CardAction.HIDE)
    }

// stepCounter lives in :overlay (WorkingLine.kt, G2/A1); same package, no import needed.

/** Idle time before an expanded side panel collapses back to the pill / approval strip ("küçük hap"). */
const val BUBBLE_EXPAND_IDLE_MS = 5_000L

/**
 * Pure collapse/expand state for the bubble's side window, driven by an injected [clock] (milliseconds).
 * A running task shows the slim pill; tapping it (or the bubble) expands the full panel, which collapses after
 * [BUBBLE_EXPAND_IDLE_MS] without a touch inside. A pending approval shows its strip instead and never
 * auto-collapses to the plain pill; expanding it returns to the strip on idle. [BubbleSideDisplay.DONE] is the
 * finished-reply notice, cleared by its own timeout. Collection updates ([onTaskRunning] / [onApprovalPending])
 * never restart the idle timer — only [onExpand] and [onTouch] do.
 */
class BubbleSideController(
    private val clock: () -> Long,
) {
    var display: BubbleSideDisplay = BubbleSideDisplay.NONE
        private set

    private var expandedAtMs: Long? = null
    private var approvalId: Int? = null

    val isExpanded: Boolean
        get() = display == BubbleSideDisplay.EXPANDED || display == BubbleSideDisplay.APPROVAL_EXPANDED

    /** Tapping the pill or the strip expands it; the bubble tap uses this to decide instead of opening the app. */
    val canExpand: Boolean
        get() = display == BubbleSideDisplay.PILL || display == BubbleSideDisplay.APPROVAL_STRIP

    /** A task is running with no approval pending: pill, unless the user already expanded the panel. */
    fun onTaskRunning() {
        approvalId = null
        when (display) {
            BubbleSideDisplay.EXPANDED -> Unit
            BubbleSideDisplay.APPROVAL_EXPANDED -> {
                display = BubbleSideDisplay.EXPANDED
                expandedAtMs = clock()
            }
            else -> {
                display = BubbleSideDisplay.PILL
                expandedAtMs = null
            }
        }
    }

    /** An approval is pending: the strip, or the expanded approval panel if the user already expanded. */
    fun onApprovalPending(id: Int) {
        val previous = display
        val changed = approvalId != id
        approvalId = id
        if (isExpanded) {
            display = BubbleSideDisplay.APPROVAL_EXPANDED
            // A different question than the one already expanded gets a fresh idle window to read it.
            if (changed && previous == BubbleSideDisplay.APPROVAL_EXPANDED) expandedAtMs = clock()
        } else {
            display = BubbleSideDisplay.APPROVAL_STRIP
            expandedAtMs = null
        }
    }

    /** Pill or strip tapped: expand and start the idle timer. Already expanded: counts as a touch. */
    fun onExpand() {
        when (display) {
            BubbleSideDisplay.PILL -> {
                display = BubbleSideDisplay.EXPANDED
                expandedAtMs = clock()
            }
            BubbleSideDisplay.APPROVAL_STRIP -> {
                display = BubbleSideDisplay.APPROVAL_EXPANDED
                expandedAtMs = clock()
            }
            BubbleSideDisplay.EXPANDED, BubbleSideDisplay.APPROVAL_EXPANDED -> onTouch()
            else -> Unit
        }
    }

    /** A touch inside the expanded panel restarts the idle timer. */
    fun onTouch() {
        if (isExpanded) expandedAtMs = clock()
    }

    /** Host tick after the idle delay: collapses an expanded panel back; true when the display changed. */
    fun onTick(): Boolean {
        val at = expandedAtMs
        val due = isExpanded && at != null && clock() - at >= BUBBLE_EXPAND_IDLE_MS
        if (due) {
            display =
                if (display == BubbleSideDisplay.APPROVAL_EXPANDED) {
                    BubbleSideDisplay.APPROVAL_STRIP
                } else {
                    BubbleSideDisplay.PILL
                }
            expandedAtMs = null
        }
        return due
    }

    /** Touch outside the window: collapse an expansion (never the strip itself); true when it changed. */
    fun onOutsideTap(): Boolean {
        if (!isExpanded) return false
        display =
            if (display == BubbleSideDisplay.APPROVAL_EXPANDED) {
                BubbleSideDisplay.APPROVAL_STRIP
            } else {
                BubbleSideDisplay.PILL
            }
        expandedAtMs = null
        return true
    }

    /** The turn ended: the done notice shows until [onDoneTimeout]. */
    fun onTaskFinished() {
        approvalId = null
        display = BubbleSideDisplay.DONE
        expandedAtMs = null
    }

    fun onDoneTimeout() {
        if (display == BubbleSideDisplay.DONE) display = BubbleSideDisplay.NONE
    }

    /** The side window was taken down (hidden, suppressed, dragged away): start clean. */
    fun onHidden() {
        approvalId = null
        display = BubbleSideDisplay.NONE
        expandedAtMs = null
    }

    /** Milliseconds until the idle collapse, or null while nothing is expanded. */
    fun remainingMs(): Long? {
        val at = expandedAtMs
        val deadline = if (isExpanded && at != null) at + BUBBLE_EXPAND_IDLE_MS else null
        return deadline?.let { (it - clock()).coerceAtLeast(0L) }
    }
}
