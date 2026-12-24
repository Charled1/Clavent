package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class MarkPricePollerTest {
    @Test fun `one fetch per tick serves every visible symbol`() =
        runBlocking {
            var calls = 0
            var requested: Set<String>? = null
            val poller =
                MarkPricePoller(
                    fetch = { symbols ->
                        calls += 1
                        requested = symbols
                        symbols.associateWith { 100.0 }
                    },
                    clock = { 1_700_000_000_000L },
                )
            val symbols = setOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT", "DOGEUSDT")
            val state = poller.tickOnce(symbols)
            assertEquals(1, calls)
            assertEquals(symbols, requested)
            assertEquals(symbols, state.prices.keys)
            assertEquals(1_700_000_000_000L, state.updatedAt)
            assertFalse(state.stale)
            assertEquals(0, state.failures)
            poller.tickOnce(symbols)
            assertEquals(2, calls)
        }

    @Test fun `empty symbol set makes no fetch call`() =
        runBlocking {
            var calls = 0
            val poller =
                MarkPricePoller(
                    fetch = {
                        calls += 1
                        emptyMap()
                    },
                    clock = { 7L },
                )
            val state = poller.tickOnce(emptySet())
            assertEquals(0, calls)
            assertTrue(state.prices.isEmpty())
            assertNull(state.updatedAt)
            assertFalse(state.stale)
        }

    @Test fun `a failed tick flags stale data and keeps the last prices`() =
        runBlocking {
            var now = 1_000L
            var fail = false
            val poller =
                MarkPricePoller(
                    fetch = {
                        if (fail) throw IOException("offline")
                        mapOf("BTCUSDT" to 100.0, "ETHUSDT" to 50.0)
                    },
                    clock = { now },
                )
            val ok = poller.tickOnce(setOf("BTCUSDT", "ETHUSDT"))
            assertFalse(ok.stale)
            fail = true
            now = 2_000L
            val stale = poller.tickOnce(setOf("BTCUSDT", "ETHUSDT"))
            assertTrue(stale.stale)
            assertEquals(1, stale.failures)
            assertEquals(1_000L, stale.updatedAt)
            assertEquals(ok.prices, stale.prices)
            assertEquals(stale, poller.state.value)
            fail = false
            now = 3_000L
            val recovered = poller.tickOnce(setOf("BTCUSDT", "ETHUSDT"))
            assertFalse(recovered.stale)
            assertEquals(0, recovered.failures)
            assertEquals(3_000L, recovered.updatedAt)
        }

    @Test fun `failure before any success is stale with no update time`() =
        runBlocking {
            val poller = MarkPricePoller(fetch = { throw IOException("offline") }, clock = { 5L })
            val state = poller.tickOnce(setOf("BTCUSDT"))
            assertTrue(state.stale)
            assertEquals(1, state.failures)
            assertNull(state.updatedAt)
            assertTrue(state.prices.isEmpty())
        }

    @Test fun `symbols are normalised and unrequested prices are dropped`() =
        runBlocking {
            var requested: Set<String>? = null
            val poller =
                MarkPricePoller(
                    fetch = { symbols ->
                        requested = symbols
                        mapOf("BTCUSDT" to 100.0, "UNREQUESTED" to 1.0)
                    },
                    clock = { 9L },
                )
            val state = poller.tickOnce(setOf("btcusdt"))
            assertEquals(setOf("BTCUSDT"), requested)
            assertEquals(mapOf("BTCUSDT" to 100.0), state.prices)
        }

    @Test fun `poll delay backs off after failures and caps`() =
        runBlocking {
            var failuresLeft = 0
            val poller =
                MarkPricePoller(
                    fetch = {
                        if (failuresLeft > 0) {
                            failuresLeft -= 1
                            throw IOException("offline")
                        }
                        mapOf("BTCUSDT" to 1.0)
                    },
                    clock = { 1L },
                )
            poller.tickOnce(setOf("BTCUSDT"))
            val healthy = poller.nextDelayMs()
            failuresLeft = 1
            poller.tickOnce(setOf("BTCUSDT"))
            val afterOne = poller.nextDelayMs()
            failuresLeft = 10
            repeat(10) { poller.tickOnce(setOf("BTCUSDT")) }
            val capped = poller.nextDelayMs()
            assertEquals(5_000L, healthy)
            assertTrue(afterOne > healthy)
            assertEquals(60_000L, capped)
        }

    @Test fun `offline banner shows with no network even before any fetch fails`() {
        // Airplane-mode finding: no fetch has failed yet (the sync is still pending and no
        // mark tick ran), but the phone plainly has no network, so the banner must show.
        assertTrue(offlineBannerVisible(online = false, syncFailed = false, marksStale = false))
    }

    @Test fun `offline banner hides only when online with fresh sync and marks`() {
        assertFalse(offlineBannerVisible(online = true, syncFailed = false, marksStale = false))
        assertTrue(offlineBannerVisible(online = true, syncFailed = true, marksStale = false))
        assertTrue(offlineBannerVisible(online = true, syncFailed = false, marksStale = true))
    }
}
