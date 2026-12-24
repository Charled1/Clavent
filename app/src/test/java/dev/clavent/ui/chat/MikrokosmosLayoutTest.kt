package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * Mikrokosmos layout (COMPOSE-SPEC §1): seeded golden-angle placement + collision relaxation.
 * Deterministic for a given size and count; centres never closer than the design minimum.
 */
class MikrokosmosLayoutTest {
    // The prototype phone frame is 390dp wide; its map area (flex) is about 366x558dp there.
    private val w = 366f
    private val h = 558f

    private fun minPair(r: MikrokosmosLayout.Result): Float {
        var best = Float.MAX_VALUE
        for (i in r.points.indices) {
            for (j in i + 1 until r.points.size) {
                val dx = r.points[j].x - r.points[i].x
                val dy = r.points[j].y - r.points[i].y
                best = minOf(best, sqrt(dx * dx + dy * dy))
            }
        }
        return best
    }

    @Test fun layoutIsDeterministicFor24Apps() {
        val a = MikrokosmosLayout.compute(w, h, 24)
        val b = MikrokosmosLayout.compute(w, h, 24)
        assertEquals(a.points, b.points)
        assertEquals(a.norms, b.norms)
        assertEquals(a.orbDiameters, b.orbDiameters)
    }

    @Test fun layoutIsDeterministicFor12Apps() {
        val a = MikrokosmosLayout.compute(w, h, 12)
        val b = MikrokosmosLayout.compute(w, h, 12)
        assertEquals(a.points, b.points)
        assertEquals(a.norms, b.norms)
    }

    @Test fun twentyFourAppsKeep54dpCentreDistance() {
        val r = MikrokosmosLayout.compute(w, h, 24)
        assertEquals(24, r.points.size)
        assertTrue("min pair ${minPair(r)}", minPair(r) >= 53.9f)
        assertEquals(minPair(r), r.minPairDp, 0.01f)
    }

    @Test fun twelveAppsKeep62dpCentreDistance() {
        val r = MikrokosmosLayout.compute(w, h, 12)
        assertEquals(12, r.points.size)
        assertTrue("min pair ${minPair(r)}", minPair(r) >= 61.9f)
    }

    @Test fun pointsStayInsideOuterEllipseAndOutOfTheCore() {
        for (n in listOf(12, 24)) {
            val r = MikrokosmosLayout.compute(w, h, n)
            val cx = w / 2
            val cy = h / 2
            val maxRX = w / 2 - 30f
            val maxRY = h / 2 - 30f
            val coreRX = minOf(104f, maxRX * 0.74f)
            val coreRY = minOf(94f, maxRY * 0.5f)
            r.points.forEach { p ->
                val ex = (p.x - cx) / maxRX
                val ey = (p.y - cy) / maxRY
                assertTrue("outside outer ellipse: $ex,$ey", ex * ex + ey * ey <= 1.001f)
                val kx = (p.x - cx) / coreRX
                val ky = (p.y - cy) / coreRY
                assertTrue("inside core ellipse: $kx,$ky", kx * kx + ky * ky >= 0.999f)
            }
        }
    }

    @Test fun orbDiametersGrowOutwardWithinTheDesignRanges() {
        val r24 = MikrokosmosLayout.compute(w, h, 24)
        r24.orbDiameters.forEach { assertTrue(it in 39.9f..46.1f) }
        val r12 = MikrokosmosLayout.compute(w, h, 12)
        r12.orbDiameters.forEach { assertTrue(it in 43.9f..48.1f) }
    }

    @Test fun edgesAreCoreSpiralAndEveryThirdChord() {
        val e24 = MikrokosmosLayout.edges(24)
        assertEquals(56, e24.size)
        assertEquals(24, e24.count { it.first == -1 })
        val e12 = MikrokosmosLayout.edges(12)
        assertEquals(28, e12.size)
        assertTrue(MikrokosmosLayout.edges(24).contains(0 to 4))
        assertTrue(MikrokosmosLayout.edges(24).contains(3 to 4))
        assertTrue(MikrokosmosLayout.edges(24).contains(23 to 0))
    }

    @Test fun neighboursAreDeduplicatedAndExcludeSelf() {
        assertEquals(listOf(23, 1, 4, 20), MikrokosmosLayout.neighbours(0, 24))
        assertEquals(listOf(0, 2), MikrokosmosLayout.neighbours(1, 3).filter { it in 0..2 })
        assertFalse(MikrokosmosLayout.neighbours(5, 24).contains(5))
    }

    @Test fun labelForTheTopmostNodeGoesBelow() {
        val r = MikrokosmosLayout.compute(w, h, 24)
        val top = r.points.indices.minByOrNull { r.points[it].y } ?: 0
        assertFalse(MikrokosmosLayout.labelAbove(top, r, "Takvim"))
    }

    @Test fun dustIs32SeededPointsInsideTheFrame() {
        val d = MikrokosmosLayout.dust()
        assertEquals(32, d.size)
        assertEquals(d, MikrokosmosLayout.dust())
        d.forEach {
            assertTrue(it.x in 0.02f..0.98f)
            assertTrue(it.y in 0.02f..0.98f)
            assertTrue(it.r in 0.5f..1.8f)
        }
    }
}
