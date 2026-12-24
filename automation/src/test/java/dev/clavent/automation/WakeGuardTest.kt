package dev.clavent.automation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wake locks are tied to one piece of work (perf/keepalive-idle B): released in finally, always. */
class WakeGuardTest {
    private class FakeLock : WakeLockHandle {
        var releases = 0
        var held = false

        override fun releaseIfHeld() {
            if (held) {
                held = false
                releases += 1
            }
        }
    }

    @Test fun `the lock is released after the work succeeds`() =
        runBlocking {
            val lock = FakeLock().apply { held = true }
            val result = withShortWakeLock({ lock }) { 42 }
            assertEquals(42, result)
            assertFalse(lock.held)
            assertEquals(1, lock.releases)
        }

    @Test fun `the lock is released when the work throws and the error propagates`() =
        runBlocking {
            val lock = FakeLock().apply { held = true }
            var thrown = false
            try {
                withShortWakeLock({ lock }) { error("boom") }
            } catch (expected: IllegalStateException) {
                thrown = true
            }
            assertTrue(thrown)
            assertFalse(lock.held)
            assertEquals(1, lock.releases)
        }

    @Test fun `the lock is released when the work is cancelled`() =
        runBlocking {
            val lock = FakeLock()
            val work = async { withShortWakeLock({ lock.apply { held = true } }) { delay(Long.MAX_VALUE) } }
            var waited = 0L
            while (!lock.held && waited < 5_000L) {
                delay(10)
                waited += 10
            }
            assertTrue(lock.held)
            work.cancel()
            var cancelled = false
            try {
                work.await()
            } catch (expected: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
            assertFalse(lock.held)
            assertEquals(1, lock.releases)
        }

    @Test fun `a lock that fails to acquire never runs the work`() =
        runBlocking {
            var ran = false
            var thrown = false
            try {
                withShortWakeLock({ error("no lock") }) { ran = true }
            } catch (expected: IllegalStateException) {
                thrown = true
            }
            assertTrue(thrown)
            assertFalse(ran)
        }
}
