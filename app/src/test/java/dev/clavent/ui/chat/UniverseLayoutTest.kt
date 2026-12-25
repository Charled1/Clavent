package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Where the apps stand: seeded golden-angle placement + collision relaxation.
 * Deterministic for a given size and count; centres never closer than the design minimum.
 */
class UniverseLayoutTest {
    // The prototype phone frame is 390dp wide; its map area (flex) is about 366x558dp there.
    private val w = 366f
    private val h = 558f

    private fun minPair(r: UniverseLayout.Result): Float {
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
        val a = UniverseLayout.compute(w, h, 24)
        val b = UniverseLayout.compute(w, h, 24)
        assertEquals(a.points, b.points)
        assertEquals(a.norms, b.norms)
    }

    @Test fun layoutIsDeterministicFor12Apps() {
        val a = UniverseLayout.compute(w, h, 12)
        val b = UniverseLayout.compute(w, h, 12)
        assertEquals(a.points, b.points)
        assertEquals(a.norms, b.norms)
    }

    @Test fun twentyFourAppsKeep54dpCentreDistance() {
        val r = UniverseLayout.compute(w, h, 24)
        assertEquals(24, r.points.size)
        assertTrue("min pair ${minPair(r)}", minPair(r) >= 53.9f)
        assertEquals(minPair(r), r.minPairDp, 0.01f)
    }

    @Test fun twelveAppsKeep62dpCentreDistance() {
        val r = UniverseLayout.compute(w, h, 12)
        assertEquals(12, r.points.size)
        assertTrue("min pair ${minPair(r)}", minPair(r) >= 61.9f)
    }

    @Test fun pointsStayInsideOuterEllipseAndOutOfTheCore() {
        for (n in listOf(12, 24)) {
            val r = UniverseLayout.compute(w, h, n)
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

    @Test fun appsKeepClearOfTheAreasAndOfEachOther() {
        val areas = UniverseLayout.ring(6, 92f)
        for ((width, height) in listOf(360f to 520f, 412f to 640f, 412f to 700f)) {
            val r = UniverseLayout.compute(width, height, UniverseSize.apps(height), areas)
            assertTrue("${r.minPairDp}", r.minPairDp >= 50f)
            r.points.forEach { p ->
                areas.forEach { a ->
                    val gap = hypot(p.x - width / 2 - a.x, p.y - height / 2 - a.y - 8f)
                    assertTrue("app on an area at $width x $height: $gap", gap >= 50f)
                }
            }
        }
    }

    @Test fun theBottomOfTheRingIsFreeForTheDay() {
        val ring = UniverseLayout.ring(6, 92f)
        assertEquals(6, ring.toSet().size)
        assertTrue(ring.none { abs(it.x) < 50f && it.y > 40f })
        assertEquals(-92f, UniverseLayout.ring(1, 92f).single().y, 0.01f)
    }

    @Test fun dustIs32SeededPointsInsideTheFrame() {
        val d = UniverseLayout.dust()
        assertEquals(32, d.size)
        assertEquals(d, UniverseLayout.dust())
        d.forEach {
            assertTrue(it.x in 0.02f..0.98f)
            assertTrue(it.y in 0.02f..0.98f)
            assertTrue(it.r in 0.5f..1.8f)
        }
    }
}
