package dev.clavent.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MascotPoseTest {
    @Test fun `only listening, thinking and working go on and every other state comes to rest`() {
        assertEquals(setOf(BubbleMood.LISTENING, BubbleMood.THINKING, BubbleMood.WORKING), BubbleMood.entries.filter { it.loops }.toSet())
        BubbleMood.entries.filterNot { it.loops }.forEach {
            assertEquals("$it", facePose(it, FACE_ONCE_MS), facePose(it, 60_000))
            assertEquals("$it", restingPose(it), facePose(it, FACE_ONCE_MS))
        }
    }

    @Test fun `every state has a picture of its own even when nothing may move`() {
        val still = BubbleMood.entries.map(::restingPose)
        assertEquals(still.size, still.toSet().size)
        assertEquals(1f, restingPose(BubbleMood.DONE).sweep, 0f)
    }

    @Test fun `amber means an answer is awaited and nothing else`() {
        assertEquals(listOf(BubbleMood.WAITING), BubbleMood.entries.filter { restingPose(it).ring == FaceRing.WAITING })
    }

    @Test fun `states glide into each other and the eyes close to change their shape`() {
        val a = restingPose(BubbleMood.IDLE)
        val b = restingPose(BubbleMood.DONE)
        assertEquals(b, between(a, b, 1f))
        val half = between(a, b, 0.5f)
        assertEquals((a.open + b.open) / 2, half.open, 0.001f)
        assertEquals(0f, half.eye, 0.001f)
        assertEquals(FaceEyes.OPEN, between(a, b, 0.4f).eyes)
        assertEquals(FaceEyes.SMILE, between(a, b, 0.6f).eyes)
    }

    @Test fun `work beats and glides`() {
        assertNotEquals(facePose(BubbleMood.WORKING, 300).open, facePose(BubbleMood.WORKING, 2_000).open)
        assertEquals(0.35f, facePose(BubbleMood.WORKING, 2_000).open, 0.001f)
    }

    @Test fun `frames run only when visible and allowed`() {
        assertTrue(ClaventMascotView.animating(attached = true, visible = true, reduceMotion = false))
        assertFalse(ClaventMascotView.animating(false, true, false))
        assertFalse(ClaventMascotView.animating(true, false, false))
        assertFalse(ClaventMascotView.animating(true, true, true))
    }

    @Test fun `a flick goes further than a slow drag`() {
        assertEquals(100f, thrownTo(100f, 0f), 0f)
        assertTrue(thrownTo(100f, 3_000f) > 400f)
    }
}
