package dev.clavent.mcp

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D.14: phone tool calls wait at the gate while the user has paused Clavent.
 *
 * All tests run on runTest's StandardTestDispatcher virtual time: the gate's expiry timer lives in
 * [backgroundScope] on the test scheduler, so it fires only when a test advances the clock — never
 * because a real thread was descheduled between two statements. Waiters are joined with runCurrent()
 * before the clock moves, so no waiter can arrive after the gate reopened.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PauseGateTest {
    @Test
    fun `open gate passes at once`() =
        runTest {
            assertTrue(PauseGate().await())
        }

    @Test
    fun `paused gate waits and resume releases true`() =
        runTest {
            val g = PauseGate(scope = backgroundScope)
            g.pause()
            assertTrue(g.paused.value)
            val w = async { g.await() }
            runCurrent()
            assertFalse(w.isCompleted)
            g.resume()
            assertTrue(w.await())
            assertFalse(g.paused.value)
        }

    @Test
    fun `stop releases false and reopens`() =
        runTest {
            val g = PauseGate(scope = backgroundScope)
            g.pause()
            val w = async { g.await() }
            runCurrent()
            g.stop()
            assertFalse(w.await())
            assertFalse(g.paused.value)
            assertTrue(g.await())
        }

    @Test
    fun `pause longer than max stops and calls onExpire once`() =
        runTest {
            val g = PauseGate(maxPauseMs = 60, scope = backgroundScope)
            var expired = 0
            g.onExpire = { expired++ }
            g.pause()
            val a = async { g.await() }
            val b = async { g.await() }
            // Both waiters join the hold now, at the current virtual time; the 60 ms expiry below
            // cannot fire before they are registered, however long the real thread is descheduled.
            runCurrent()
            assertFalse(a.isCompleted)
            assertFalse(b.isCompleted)
            advanceTimeBy(60)
            runCurrent()
            assertFalse(a.await())
            assertFalse(b.await())
            assertEquals(1, expired)
            assertFalse(g.paused.value)
        }

    @Test
    fun `expiry stops the work before a waiter is released`() =
        runTest {
            val g = PauseGate(maxPauseMs = 30, scope = backgroundScope)
            var expired = 0
            // release() runs onExpire before completing the waiters, so the waiter below can only
            // return after this has run — no real-time delay is needed to prove the ordering.
            g.onExpire = { expired++ }
            g.pause()
            val w = async { g.await() }
            runCurrent()
            advanceTimeBy(30)
            runCurrent()
            assertFalse(w.await())
            assertEquals(1, expired)
        }

    @Test
    fun `resume before max cancels expiry`() =
        runTest {
            val g = PauseGate(maxPauseMs = 80, scope = backgroundScope)
            var expired = 0
            g.onExpire = { expired++ }
            g.pause()
            advanceTimeBy(20)
            g.resume()
            advanceTimeBy(150)
            assertEquals(0, expired)
        }

    @Test
    fun `pausing twice keeps the first deadline`() =
        runTest {
            val g = PauseGate(maxPauseMs = 80, scope = backgroundScope)
            var expired = 0
            g.onExpire = { expired++ }
            g.pause()
            advanceTimeBy(50)
            g.pause()
            advanceTimeBy(30)
            runCurrent()
            assertEquals(1, expired)
        }
}
