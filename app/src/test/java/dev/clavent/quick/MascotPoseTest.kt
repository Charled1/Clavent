package dev.clavent.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MascotPoseTest {
    @Test fun `idle blinks briefly every four seconds`() {
        assertTrue(mascotPose(BubbleMood.IDLE, 100, false).eyesClosed)
        assertFalse(mascotPose(BubbleMood.IDLE, 1000, false).eyesClosed)
    }

    @Test fun `working spins a ring`() {
        assertEquals(90f, mascotPose(BubbleMood.WORKING, 400, false).ringAngle!!, 0.01f)
        assertNull(mascotPose(BubbleMood.IDLE, 400, false).ringAngle)
    }

    @Test fun `waiting pulses with an alert badge`() {
        val p = mascotPose(BubbleMood.WAITING, 225, false)
        assertTrue(p.pulse > 1.05f)
        assertEquals(Badge.ALERT, p.badge)
    }

    @Test fun `done shows a check`() {
        assertEquals(Badge.CHECK, mascotPose(BubbleMood.DONE, 0, false).badge)
    }

    @Test fun `listening has waves and still arms`() {
        val p = mascotPose(BubbleMood.LISTENING, 0, false)
        assertEquals(3, p.waves.size)
        assertEquals(0f, p.armSwing, 0f)
    }

    @Test fun `reduce motion is still but keeps badges`() {
        BubbleMood.entries.forEach { m ->
            listOf(0L, 100L, 225L, 777L).forEach { t ->
                val p = mascotPose(m, t, true)
                assertNull("$m ring", p.ringAngle)
                assertEquals("$m pulse", 1f, p.pulse, 0f)
                assertEquals("$m bob", 0f, p.bob, 0f)
                assertFalse("$m eyes", p.eyesClosed)
                assertEquals("$m badge", mascotPose(m, t, false).badge, p.badge)
            }
        }
    }

    @Test fun `frames run only when visible and allowed`() {
        assertTrue(ClaventMascotView.animating(attached = true, visible = true, reduceMotion = false))
        assertFalse(ClaventMascotView.animating(false, true, false))
        assertFalse(ClaventMascotView.animating(true, false, false))
        assertFalse(ClaventMascotView.animating(true, true, true))
    }

    @Test fun bubbleMoodSelectsWingOpeningAndOnlyApprovalIsAmber() {
        assertEquals(0.68f, BubbleMood.IDLE.visual().opening)
        assertEquals(0.84f, BubbleMood.LISTENING.visual().opening)
        assertEquals(1f, BubbleMood.WORKING.visual().opening)
        assertEquals(0.88f, BubbleMood.WAITING.visual().opening)
        assertEquals(1.12f, BubbleMood.DONE.visual().opening)
        assertEquals(listOf(BubbleMood.WAITING), BubbleMood.entries.filter { it.visual().amber })
    }
}
