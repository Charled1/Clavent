package dev.clavent.selfadb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SelfAdbRetryTest {
    @Test fun `backoff doubles from the base and is capped`() {
        assertEquals(1_000L, RetryBackoff.delayMs(0, 1_000L, 30_000L))
        assertEquals(2_000L, RetryBackoff.delayMs(1, 1_000L, 30_000L))
        assertEquals(4_000L, RetryBackoff.delayMs(2, 1_000L, 30_000L))
        assertEquals(30_000L, RetryBackoff.delayMs(9, 1_000L, 30_000L))
        assertEquals(30_000L, RetryBackoff.delayMs(40, 1_000L, 30_000L))
    }

    @Test fun `the connect policy resets its streak on success`() {
        val policy = ConnectRetryPolicy(maxAttempts = 4, baseMs = 1_000L, maxMs = 30_000L)
        assertEquals(1_000L, policy.recordFailure())
        assertEquals(2_000L, policy.recordFailure())
        assertEquals(2, policy.consecutiveFailures)
        policy.recordSuccess()
        assertEquals(0, policy.consecutiveFailures)
        assertEquals(1_000L, policy.recordFailure())
    }

    @Test fun `connect retries with backoff then succeeds and resets`() =
        runBlocking {
            val policy = ConnectRetryPolicy(maxAttempts = 4, baseMs = 1_000L, maxMs = 30_000L)
            val sleeps = mutableListOf<Long>()
            var attempts = 0
            val result =
                withConnectRetry(policy, sleep = { sleeps += it }) {
                    attempts++
                    if (attempts < 3) throw IOException("port gone")
                    "connected"
                }
            assertEquals("connected", result)
            assertEquals(3, attempts)
            assertEquals(listOf(1_000L, 2_000L), sleeps)
            assertEquals(0, policy.consecutiveFailures)
        }

    @Test fun `connect gives up after the bounded attempts with the last failure`() =
        runBlocking {
            val policy = ConnectRetryPolicy(maxAttempts = 3, baseMs = 1_000L, maxMs = 30_000L)
            val sleeps = mutableListOf<Long>()
            var attempts = 0
            val error =
                assertThrows(IOException::class.java) {
                    runBlocking {
                        withConnectRetry(policy, sleep = { sleeps += it }) {
                            attempts++
                            throw IOException("still gone $attempts")
                        }
                    }
                }
            assertEquals("still gone 3", error.message)
            assertEquals(3, attempts)
            assertEquals(listOf(1_000L, 2_000L), sleeps)
        }

    @Test fun `pairing ports are tried per port past IO and runtime failures`() {
        val tried = mutableListOf<Int>()
        val paired =
            tryPairingPorts(listOf(1111, 2222, 3333)) { port ->
                tried += port
                when (port) {
                    1111 -> throw IOException("connection refused")
                    2222 -> throw IllegalArgumentException("crypto blew up")
                    else -> Unit
                }
            }
        assertTrue(paired)
        assertEquals(listOf(1111, 2222, 3333), tried)
    }

    @Test fun `pairing ports all failing ends false instead of throwing`() {
        val paired =
            tryPairingPorts(listOf(1111, 2222)) { port ->
                throw AdbPairingException(AdbPairingException.Reason.WRONG_CODE, "port $port")
            }
        assertFalse(paired)
    }

    @Test fun `boot waits for wifi then writes twice`() =
        runBlocking {
            var waits = 0
            var writes = 0
            val sleeps = mutableListOf<Long>()
            val written =
                BootWifiReenable.run(
                    awaitWifi = {
                        waits++
                        waits >= 3
                    },
                    writeWifiEnabled = {
                        writes++
                        true
                    },
                    sleep = { sleeps += it },
                )
            assertTrue(written)
            assertEquals(3, waits)
            assertEquals(2, writes)
            assertEquals(
                listOf(
                    BootWifiReenable.WIFI_WAIT_BASE_MS,
                    BootWifiReenable.WIFI_WAIT_BASE_MS * 2,
                    BootWifiReenable.WRITE_RETRY_DELAY_MS,
                ),
                sleeps,
            )
        }

    @Test fun `boot never writes while wifi never arrives`() =
        runBlocking {
            var writes = 0
            val written =
                BootWifiReenable.run(
                    awaitWifi = { false },
                    writeWifiEnabled = {
                        writes++
                        true
                    },
                    sleep = {},
                )
            assertFalse(written)
            assertEquals(0, writes)
        }

    @Test fun `boot writes twice even when wifi is already up`() =
        runBlocking {
            var writes = 0
            val written =
                BootWifiReenable.run(
                    awaitWifi = { true },
                    writeWifiEnabled = {
                        writes++
                        true
                    },
                    sleep = {},
                )
            assertTrue(written)
            assertEquals(2, writes)
        }
}
