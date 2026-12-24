package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClaventMotionTest {
    @Test fun flightBowsOutAndReturnsOnTheOtherSideWithoutJumping() {
        val home = androidx.compose.ui.geometry.Offset(30f, 60f)
        val app = androidx.compose.ui.geometry.Offset(140f, 60f)
        assertEquals(home, flightPoint(home, app, 0L))
        assertEquals(app, flightPoint(home, app, 760L))
        assertEquals(home, flightPoint(home, app, FLIGHT_MS))
        assertTrue(flightPoint(home, app, 330L).y > home.y)
        assertTrue(flightPoint(home, app, 1200L).y < home.y)
        assertEquals(home, flightPoint(home, home, 330L))
    }

    @Test fun characterTouchesTheAppOnceAndReturnsHome() {
        assertEquals(0f, flightProgress(-1), 0f)
        assertEquals(0f, flightProgress(0), 0f)
        assertEquals(1f, flightProgress(700), 0f)
        assertEquals(1f, flightProgress(890), 0f)
        assertEquals(0f, flightProgress(FLIGHT_MS), 0f)
        val frames = (0L..FLIGHT_MS).map(::flightProgress)
        assertTrue(frames.all { it in 0f..1f })
        assertTrue(frames.take(700).zipWithNext().all { (a, b) -> a <= b })
        assertTrue(frames.drop(890).zipWithNext().all { (a, b) -> a >= b })
    }
}
