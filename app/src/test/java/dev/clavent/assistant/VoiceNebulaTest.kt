package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.sign

/** Round 3 · A: while a job runs the stars slide out to a faint ring at the screen's edges. */
class VoiceNebulaTest {
    @Test fun `at rest a star keeps its own place`() {
        val (x, y) = VoiceNebula.edgeTarget(130f, 300f, 160f, 330f, 160f, 330f, progress = 0f, depth = 0.5f)
        assertEquals(130f, x, 0.01f)
        assertEquals(300f, y, 0.01f)
    }

    @Test fun `working pushes it out to the edge in the same direction`() {
        val (x, y) = VoiceNebula.edgeTarget(140f, 310f, 160f, 330f, 160f, 330f, progress = 1f, depth = 0.5f)
        assertTrue(hypot((x - 160f) / 160f, (y - 330f) / 330f) >= 0.85f)
        assertEquals(-1f, sign(x - 160f))
        assertEquals(-1f, sign(y - 330f))
    }

    @Test fun `a star right on the centre still goes somewhere`() {
        val (x, y) = VoiceNebula.edgeTarget(160f, 330f, 160f, 330f, 160f, 330f, progress = 1f, depth = 0.2f)
        assertTrue(hypot(x - 160f, y - 330f) > 100f)
    }
}
