package dev.clavent.engine

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Final review I3: an engine started by a prewarm (no busy change follows) must still shut down when idle.
 * Virtual time: on the real clock a loaded PC could leave the timer without a thread for longer than the test waited.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IdleTimerTest {
    private var fired = 0

    @Test
    fun useWhileIdleArmsTheTimer() =
        runTest {
            val t = IdleTimer(backgroundScope, 100) { fired++ }
            t.touch() // a prewarm: the engine was used, no chat is busy
            advanceTimeBy(99)
            assertEquals(0, fired)
            advanceTimeBy(1000)
            assertEquals(1, fired)
        }

    @Test
    fun busyHoldsTheTimerUntilIdleAgain() =
        runTest {
            val t = IdleTimer(backgroundScope, 100) { fired++ }
            t.setBusy(true)
            t.touch()
            advanceTimeBy(1000)
            assertEquals(0, fired)
            t.setBusy(false)
            advanceTimeBy(1000)
            assertEquals(1, fired)
        }

    @Test
    fun useRestartsTheWait() =
        runTest {
            val t = IdleTimer(backgroundScope, 250) { fired++ }
            t.touch()
            advanceTimeBy(150)
            t.cancel() // client() in progress
            t.touch()
            advanceTimeBy(150)
            assertEquals(0, fired)
            advanceTimeBy(1000)
            assertEquals(1, fired)
        }
}
