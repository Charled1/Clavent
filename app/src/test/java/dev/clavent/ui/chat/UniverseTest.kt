package dev.clavent.ui.chat

import androidx.compose.ui.geometry.Offset
import dev.clavent.quick.BubbleMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The motion and the choices of the universe, without a screen (ADR-0122). */
class UniverseTest {
    @Test fun theThrownLightLandsOnTheApp() {
        val face = Offset(10f, 20f)
        val app = Offset(110f, 20f)
        assertEquals(face, UniverseMotion.bow(face, app, UniverseMotion.flight(0)))
        assertEquals(app, UniverseMotion.bow(face, app, UniverseMotion.flight(UniverseMotion.FLY_MS.toLong())))
        assertTrue("a bow, not a line", UniverseMotion.bow(face, app, 0.5f).y > face.y + 5f)
        val way = (0L..700L).map(UniverseMotion::flight)
        assertTrue(way.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test fun theAppJumpsOnceWhenTheLightArrives() {
        val landed = UniverseMotion.FLY_MS.toLong()
        assertEquals(0f, UniverseMotion.hop(landed - 1), 0f)
        assertTrue(UniverseMotion.hop(landed + 230) > 0.95f)
        assertEquals(0f, UniverseMotion.hop(landed + 500), 0f)
    }

    @Test fun everyStarIsFullyOutWhenTheBeginningIsOver() {
        repeat(UniverseSize.MOST) { rank ->
            assertEquals(0f, UniverseMotion.birth(rank, 0), 0.001f)
            assertEquals(1f, UniverseMotion.birth(rank, UniverseMotion.BIRTH_MS), 0.001f)
        }
    }

    @Test fun aSmallMapKeepsTheNamedApp() {
        assertEquals((0..15).toList(), UniverseSize.shown(24, 16, 3))
        assertEquals((0..14).toList() + 20, UniverseSize.shown(24, 16, 20))
        assertEquals(listOf(0, 1, 2), UniverseSize.shown(3, 16, -1))
        assertEquals(emptyList<Int>(), UniverseSize.shown(0, 16, -1))
        assertTrue(UniverseSize.apps(700f) > UniverseSize.apps(350f))
        assertEquals(false, UniverseSize.ring(300f))
    }

    @Test fun theFaceShowsAQuestionBeforeEverythingElse() {
        assertEquals(BubbleMood.WAITING, atlasMood(waits = true, works = true, smiles = true))
        assertEquals(BubbleMood.DONE, atlasMood(waits = false, works = true, smiles = true))
        assertEquals(BubbleMood.WORKING, atlasMood(waits = false, works = true, smiles = false))
        assertEquals(BubbleMood.IDLE, atlasMood(waits = false, works = false, smiles = false))
    }
}
