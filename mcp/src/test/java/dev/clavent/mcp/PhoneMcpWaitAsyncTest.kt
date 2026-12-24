package dev.clavent.mcp

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Perf report #4: the async twin of [PhoneMcpWait.awaitVerified], so warm-up can wait without blocking a thread. */
class PhoneMcpWaitAsyncTest {
    @Test fun waitsReReadingThePortUntilTheProbePasses() =
        runBlocking {
            val ports = listOf(null, 8765, 8770)
            var read = 0
            val probed = mutableListOf<Int>()
            val slept = mutableListOf<Long>()
            val port =
                PhoneMcpWait.awaitVerifiedAsync(
                    readPort = { ports[minOf(read++, ports.lastIndex)] },
                    probe = { p ->
                        probed += p
                        p == 8770
                    },
                    sleep = { slept += it },
                )
            assertEquals(8770, port)
            assertEquals(listOf(8765, 8770), probed)
            assertEquals(2, slept.size)
        }

    @Test fun givesUpAfterTheAttemptsWhenNothingVerifies() =
        runBlocking {
            var tries = 0
            val port =
                PhoneMcpWait.awaitVerifiedAsync(
                    readPort = { 8765 },
                    probe = {
                        tries++
                        false
                    },
                    sleep = {},
                )
            assertNull(port)
            assertEquals(PhoneMcpWait.PROBE_ATTEMPTS, tries)
        }
}
