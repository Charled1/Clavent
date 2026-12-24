package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The onCreate/onStartCommand double-bind race: a second bind while one runs must not start another. */
class PhoneMcpBindGateTest {
    @Test fun `a second run while one is in flight is skipped, and a later retry still runs`() {
        val gate = PhoneMcpBindGate()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val runs = AtomicInteger(0)
        val first =
            Thread {
                gate.tryRun {
                    runs.incrementAndGet()
                    entered.countDown()
                    release.await()
                }
            }.apply { isDaemon = true }
        first.start()
        assertTrue(entered.await(TIMEOUT_S, TimeUnit.SECONDS))
        // The in-flight bind is the onCreate one; this is the onStartCommand one arriving right after.
        assertFalse(gate.tryRun { runs.incrementAndGet() })
        assertEquals(1, runs.get())
        release.countDown()
        first.join(TIMEOUT_S * 1000)
        // A genuine failure may be retried by a later start command once the gate is free again.
        assertTrue(gate.tryRun { runs.incrementAndGet() })
        assertEquals(2, runs.get())
    }

    @Test fun `a throwing block still frees the gate for the next retry`() {
        val gate = PhoneMcpBindGate()
        runCatching {
            gate.tryRun { throw IllegalStateException("bind failed") }
        }
        val runs = AtomicInteger(0)
        assertTrue(gate.tryRun { runs.incrementAndGet() })
        assertEquals(1, runs.get())
    }

    private companion object {
        const val TIMEOUT_S = 5L
    }
}
