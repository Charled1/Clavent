package dev.clavent.bubble

import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Stitch 27 panel derivation: the percent and the step rows come straight from the agent's step list. */
class BubblePanelStateTest {
    @Test fun `no step list means no percent and no rows`() {
        assertNull(bubbleProgressPercent(null))
        assertEquals(emptyList<BubbleStepUi>(), bubbleStepsUi(null))
    }

    @Test fun `empty list means no percent`() {
        assertNull(bubbleProgressPercent(StreamEvent.Steps(done = 0, total = 0)))
    }

    @Test fun `percent is done over total, clamped`() {
        assertEquals(67, bubbleProgressPercent(StreamEvent.Steps(done = 2, total = 3)))
        assertEquals(100, bubbleProgressPercent(StreamEvent.Steps(done = 3, total = 3)))
        assertEquals(100, bubbleProgressPercent(StreamEvent.Steps(done = 5, total = 3)))
        assertEquals(0, bubbleProgressPercent(StreamEvent.Steps(done = 0, total = 4)))
    }

    @Test fun `rows keep the agent wording and order`() {
        val steps =
            StreamEvent.Steps(
                done = 1,
                total = 3,
                items =
                    listOf(
                        Step("Contact found", StepState.DONE),
                        Step("Draft written", StepState.ACTIVE),
                        Step("Send it", StepState.PENDING),
                    ),
            )
        assertEquals(
            listOf(
                BubbleStepUi("Contact found", StepState.DONE),
                BubbleStepUi("Draft written", StepState.ACTIVE),
                BubbleStepUi("Send it", StepState.PENDING),
            ),
            bubbleStepsUi(steps),
        )
    }

    private val longSteps =
        listOf(
            BubbleStepUi("One", StepState.DONE),
            BubbleStepUi("Two", StepState.DONE),
            BubbleStepUi("Three", StepState.ACTIVE),
            BubbleStepUi("Four", StepState.PENDING),
        )

    @Test fun `with an approval every step stays reachable`() {
        assertEquals(longSteps, bubbleVisibleSteps(longSteps, hasApproval = true))
    }

    @Test fun `without an approval only the current step shows`() {
        assertEquals(
            listOf(BubbleStepUi("Three", StepState.ACTIVE)),
            bubbleVisibleSteps(longSteps, hasApproval = false),
        )
    }

    @Test fun `without an active step the compact panel shows the last step`() {
        val steps =
            listOf(
                BubbleStepUi("One", StepState.DONE),
                BubbleStepUi("Two", StepState.PENDING),
            )
        assertEquals(listOf(BubbleStepUi("Two", StepState.PENDING)), bubbleVisibleSteps(steps, hasApproval = false))
    }

    @Test fun `no steps means no visible steps`() {
        assertEquals(emptyList<BubbleStepUi>(), bubbleVisibleSteps(emptyList(), hasApproval = false))
        assertEquals(emptyList<BubbleStepUi>(), bubbleVisibleSteps(emptyList(), hasApproval = true))
    }

    @Test fun `pill text is ellipsized to about twenty two chars`() {
        assertEquals("Short", bubbleEllipsize("Short"))
        assertEquals("1234567890123456789012", bubbleEllipsize("1234567890123456789012"))
        val long = bubbleEllipsize("Maç detayını çek ve anlat lütfen")
        assertEquals(22, long.length)
        assertEquals("Maç detayını çek ve a…", long)
    }

    @Test fun `the pill label prefers the active step`() {
        val steps =
            listOf(
                BubbleStepUi("Done step", StepState.DONE),
                BubbleStepUi("Active step text here", StepState.ACTIVE),
                BubbleStepUi("Later step", StepState.PENDING),
            )
        assertEquals("Active step text here", bubblePillLabel(steps, "Task running · Thinking…"))
    }

    @Test fun `the pill label falls back to the last step then the header status`() {
        val steps =
            listOf(
                BubbleStepUi("One", StepState.DONE),
                BubbleStepUi("Two last step", StepState.PENDING),
            )
        assertEquals("Two last step", bubblePillLabel(steps, "Task running · Thinking…"))
        assertEquals("Thinking…", bubblePillLabel(emptyList(), "Task running · Thinking…"))
        assertEquals("Plain header", bubblePillLabel(emptyList(), "Plain header"))
    }

    @Test fun `the pill label ellipsizes a long current step`() {
        val steps = listOf(BubbleStepUi("Maç detayını çek ve anlat lütfen", StepState.ACTIVE))
        assertEquals("Maç detayını çek ve a…", bubblePillLabel(steps, "Task running"))
    }
}
