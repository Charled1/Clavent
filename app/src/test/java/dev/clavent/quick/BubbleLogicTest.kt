package dev.clavent.quick

import dev.clavent.chat.StreamEvent
import dev.clavent.chat.TurnEnd
import dev.clavent.chat.activeSteps
import dev.clavent.ui.screenContextPrefix
import dev.clavent.voice.VoiceError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleLogicTest {
    private val step = BubbleLine("Ekran okunuyor", BubbleLine.Kind.STEP)

    @Test fun `listening beats everything`() {
        assertEquals(BubbleMood.LISTENING, bubbleMood(step, waiting = true, listening = true, end = TurnEnd.DONE))
    }

    @Test fun `waiting beats working`() {
        assertEquals(BubbleMood.WAITING, bubbleMood(step, waiting = true, listening = false, end = null))
    }

    @Test fun `a step is working, no step is thinking, a pause is still`() {
        fun mood(kind: BubbleLine.Kind) = bubbleMood(BubbleLine("x", kind), waiting = false, listening = false, end = null)
        assertEquals(BubbleMood.WORKING, mood(BubbleLine.Kind.STEP))
        assertEquals(BubbleMood.THINKING, mood(BubbleLine.Kind.THINKING))
        assertEquals(BubbleMood.IDLE, mood(BubbleLine.Kind.PAUSED))
    }

    @Test fun `done only when nothing else, idle by default`() {
        assertEquals(BubbleMood.DONE, bubbleMood(null, waiting = false, listening = false, end = TurnEnd.DONE))
        assertEquals(BubbleMood.WORKING, bubbleMood(step, waiting = false, listening = false, end = TurnEnd.DONE))
        assertEquals(BubbleMood.IDLE, bubbleMood(null, waiting = false, listening = false, end = null))
    }

    @Test fun `second tap inside window is double`() {
        assertTrue(secondTapIsDouble(1000, 1250, 300))
        assertFalse(secondTapIsDouble(1000, 1400, 300))
        assertFalse(secondTapIsDouble(null, 1000, 300))
    }

    @Test fun `double tap sends only over an app and when idle`() {
        assertEquals(DoubleTapAction.SEND_SCREEN, doubleTapAction("Chrome", false))
        assertEquals(DoubleTapAction.OPEN_CARD, doubleTapAction(null, false))
        assertEquals(DoubleTapAction.OPEN_CARD, doubleTapAction("Chrome", true))
    }

    @Test fun `drag cancels a hold`() {
        assertEquals(PressOutcome.CANCEL_FOR_DRAG, pressOutcome(moved = true, heard = "merhaba"))
        assertEquals(PressOutcome.NOTHING, pressOutcome(false, "  "))
        assertEquals(PressOutcome.SEND, pressOutcome(false, "merhaba"))
    }

    @Test fun `words said while Orion is busy go to the card, never into the running turn`() {
        assertEquals(PressOutcome.TO_CARD, pressOutcome(moved = false, heard = "merhaba", busy = true))
        assertEquals(PressOutcome.NOTHING, pressOutcome(false, " ", busy = true))
        assertEquals(PressOutcome.CANCEL_FOR_DRAG, pressOutcome(true, "merhaba", busy = true))
    }

    @Test fun `push to talk adds screen context over an app`() {
        assertEquals(screenContextPrefix("Chrome") + "ara", pushToTalkMessage("Chrome", " ara "))
        assertEquals("ara", pushToTalkMessage(null, "ara"))
    }

    @Test fun `hold falls back to the card without permission or recogniser`() {
        assertTrue(holdFallback(VoiceError.PERMISSION))
        assertTrue(holdFallback(VoiceError.UNAVAILABLE))
        assertFalse(holdFallback(VoiceError.NETWORK))
        assertFalse(holdFallback(VoiceError.UNKNOWN))
    }

    @Test fun `card shows screen actions only over an idle app`() {
        assertEquals(listOf(CardAction.SUMMARIZE, CardAction.TRANSLATE, CardAction.OPEN_APP, CardAction.HIDE), cardActions("Chrome", false))
        assertEquals(listOf(CardAction.OPEN_APP, CardAction.HIDE), cardActions(null, false))
        assertEquals(listOf(CardAction.OPEN_APP, CardAction.HIDE), cardActions("Chrome", true))
    }

    @Test fun `step counter shows the step under way, never past the total`() {
        assertEquals(2 to 5, stepCounter(StreamEvent.Steps(done = 1, total = 5)))
        assertEquals(1 to 3, stepCounter(StreamEvent.Steps(0, 3)))
        assertEquals(3 to 3, stepCounter(StreamEvent.Steps(3, 3)))
    }

    @Test fun `no counter without a list of at least two steps`() {
        assertNull(stepCounter(null))
        assertNull(stepCounter(StreamEvent.Steps(0, 0)))
        assertNull(stepCounter(StreamEvent.Steps(0, 1)))
    }

    @Test fun `the bubble follows the steps of a working chat`() {
        val a = StreamEvent.Steps(1, 4)
        val b = StreamEvent.Steps(2, 3)
        assertEquals(b, activeSteps(listOf(false to a, true to b)))
        assertEquals(a, activeSteps(listOf(true to null, true to a)))
        assertNull(activeSteps(listOf(false to a)))
    }

    @Test fun `a running task starts as the slim pill`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.NONE, side.display)
        side.onTaskRunning()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
        assertTrue(side.canExpand)
        assertFalse(side.isExpanded)
        now = 60_000L
        assertFalse(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
    }

    @Test fun `tapping the pill expands and idle five seconds collapses back`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onExpand()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.EXPANDED, side.display)
        assertTrue(side.isExpanded)
        now = 4_999L
        assertFalse(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.EXPANDED, side.display)
        now = 5_000L
        assertTrue(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
    }

    @Test fun `a touch inside the expanded panel resets the collapse timer`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onExpand()
        now = 4_000L
        side.onTouch()
        now = 8_000L
        assertFalse(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.EXPANDED, side.display)
        now = 9_001L
        assertTrue(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
    }

    @Test fun `running updates do not extend an expanded panel`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onExpand()
        now = 4_000L
        side.onTaskRunning()
        now = 5_001L
        assertTrue(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
    }

    @Test fun `an approval becomes a strip that never auto-collapses to the pill`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onApprovalPending(7)
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_STRIP, side.display)
        now = 120_000L
        assertFalse(side.onTick())
        assertFalse(side.onOutsideTap())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_STRIP, side.display)
    }

    @Test fun `tapping the strip expands the approval and idle returns to the strip`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onApprovalPending(3)
        side.onExpand()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_EXPANDED, side.display)
        now = 5_000L
        assertTrue(side.onTick())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_STRIP, side.display)
    }

    @Test fun `an approval arriving while expanded keeps the panel expanded`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onExpand()
        side.onApprovalPending(9)
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_EXPANDED, side.display)
        side.onTaskRunning()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.EXPANDED, side.display)
    }

    @Test fun `outside tap collapses an expanded panel but not the strip`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onExpand()
        assertTrue(side.onOutsideTap())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
        side.onApprovalPending(4)
        assertFalse(side.onOutsideTap())
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.APPROVAL_STRIP, side.display)
    }

    @Test fun `the done notice collapses only on its timeout`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onTaskRunning()
        side.onTaskFinished()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.DONE, side.display)
        assertFalse(side.onTick())
        side.onDoneTimeout()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.NONE, side.display)
        side.onTaskRunning()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.PILL, side.display)
    }

    @Test fun `hidden clears the side state`() {
        var now = 0L
        val side = BubbleSideController(clock = { now })
        side.onApprovalPending(1)
        side.onHidden()
        assertEquals(dev.clavent.bubble.BubbleSideDisplay.NONE, side.display)
        assertFalse(side.canExpand)
    }
}
