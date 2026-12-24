package dev.clavent.ui.nebula

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** Taslak 3 · C (user pick 2026-12-06): Clavent as a particle nebula that gathers into the constellation and a four-armed form. */
class ClaventNebulaTest {
    private fun distToSegment(
        p: ClaventNebula.Pt,
        a: ClaventNebula.Pt,
        b: ClaventNebula.Pt,
    ): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val u = (((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + u * dx), p.y - (a.y + u * dy))
    }

    @Test fun `the seven named stars sit where Orion has them`() {
        val s = ClaventNebula.STARS.associateBy { it.name }
        assertEquals(8, s.size)
        assertTrue(s.getValue("betelgeuse").x < 0 && s.getValue("betelgeuse").y < 0)
        assertTrue(s.getValue("rigel").x > 0 && s.getValue("rigel").y > 0)
        assertEquals(listOf("alnitak", "alnilam", "mintaka"), ClaventNebula.BELT.map { ClaventNebula.STARS[it].name })
    }

    @Test fun `the constellation cloud stays on the stars and lines`() {
        val pts = ClaventNebula.constellation(400, seed = 7)
        assertEquals(400, pts.size)
        pts.forEach { p ->
            val near =
                ClaventNebula.STARS.any { hypot(p.x - it.x, p.y - it.y) < 0.2f } ||
                    ClaventNebula.LINES.any { (a, b) -> distToSegment(p, ClaventNebula.STARS[a].pt, ClaventNebula.STARS[b].pt) < 0.08f }
            assertTrue("$p", near)
        }
    }

    @Test fun `the four armed form fits the frame and is the same every run`() {
        val a = ClaventNebula.arms(400, seed = 7)
        assertEquals(a, ClaventNebula.arms(400, seed = 7))
        a.forEach { assertTrue("$it", it.x in -1.1f..1.1f && it.y in -1.1f..1.1f) }
    }

    @Test fun `morph rests on the constellation when motion is off and stays in range`() {
        assertEquals(0f, ClaventNebula.morph(12_345, reduceMotion = true), 0f)
        (0L..20_000L step 250).forEach { t -> assertTrue(ClaventNebula.morph(t, false) in 0f..1f) }
        assertTrue((0L..20_000L step 250).any { ClaventNebula.morph(it, false) > 0.9f })
    }

    @Test fun `the comet leaves and comes back`() {
        assertEquals(0f, ClaventNebula.cometPull(0f, 0), 0f)
        assertEquals(0f, ClaventNebula.cometPull(1f, 0), 0.001f)
        assertTrue(ClaventNebula.cometPull(0.5f, 0) > 0.8f)
        assertTrue(ClaventNebula.cometPull(0.2f, ClaventNebula.COMET - 1) < ClaventNebula.cometPull(0.2f, 0))
    }

    @Test fun `working lights the belt stars in turn`() {
        assertEquals(listOf(0, 1, 2, 0), listOf(0L, 240L, 480L, 720L).map { ClaventNebula.beltLit(it) })
    }

    @Test fun `the nebula drifts slowly`() {
        val step = (0L..60_000L step 100).maxOf { kotlin.math.abs(ClaventNebula.morph(it + 100, false) - ClaventNebula.morph(it, false)) }
        assertTrue("fastest morph step $step", step < 0.025f)
    }

    @Test fun `the sky is a calm star field over the whole frame, the same every run`() {
        val sky = ClaventNebula.sky(90, seed = 7)
        assertEquals(90, sky.size)
        assertEquals(sky, ClaventNebula.sky(90, seed = 7))
        sky.forEach { s ->
            assertTrue(s.x in 0f..1f && s.y in 0f..1f)
            assertTrue(s.size in 0.4f..1.4f)
        }
        assertTrue(sky.any { it.x < 0.2f } && sky.any { it.x > 0.8f } && sky.any { it.y < 0.2f } && sky.any { it.y > 0.8f })
    }
}
