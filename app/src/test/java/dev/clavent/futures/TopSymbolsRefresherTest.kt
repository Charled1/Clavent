package dev.clavent.futures

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TopSymbolsRefresherTest {
    private val hour = TopSymbolsRefresher.MAX_AGE_MS
    private val now = 10 * hour

    private fun settings() = FuturesSettings(FuturesSettingsTest.FakePrefs(), FuturesSettingsTest.FakeSecrets(), InMemoryFuturesStore())

    @Test fun fetchesWhenNeverFetched() =
        runBlocking {
            val s = settings()
            assertTrue(TopSymbolsRefresher({ listOf("ETHUSDT") }, s, { now }).refreshIfStale())
            assertEquals(listOf("ETHUSDT"), s.watchlist.value)
            assertEquals(now, s.watchlistUpdatedAt.value)
        }

    @Test fun skipsWhenFresh() =
        runBlocking {
            val s = settings()
            s.setAutoWatchlist(listOf("BTCUSDT"), now - 59 * 60_000L)
            var calls = 0
            assertFalse(
                TopSymbolsRefresher({
                    calls++
                    listOf("ETHUSDT")
                }, s, { now }).refreshIfStale(),
            )
            assertEquals(0, calls)
        }

    @Test fun fetchesWhenStale() =
        runBlocking {
            val s = settings()
            s.setAutoWatchlist(listOf("BTCUSDT"), now - 61 * 60_000L)
            assertTrue(TopSymbolsRefresher({ listOf("ETHUSDT") }, s, { now }).refreshIfStale())
            assertEquals(listOf("ETHUSDT"), s.watchlist.value)
        }

    @Test fun emptyFetchKeepsCache() =
        runBlocking {
            val s = settings()
            s.setAutoWatchlist(listOf("BTCUSDT"), 1L)
            assertFalse(TopSymbolsRefresher({ emptyList() }, s, { now }).refreshIfStale())
            assertEquals(listOf("BTCUSDT"), s.watchlist.value)
            assertEquals(1L, s.watchlistUpdatedAt.value)
        }

    @Test fun failureKeepsCacheAndTimestamp() =
        runBlocking {
            val s = settings()
            s.setAutoWatchlist(listOf("BTCUSDT"), 1L)
            assertFalse(TopSymbolsRefresher({ throw IOException("offline") }, s, { now }).refreshIfStale())
            assertEquals(listOf("BTCUSDT"), s.watchlist.value)
            assertEquals(1L, s.watchlistUpdatedAt.value)
        }

    @Test fun cancellationPropagates() {
        val s = settings()
        assertThrows(CancellationException::class.java) {
            runBlocking { TopSymbolsRefresher({ throw CancellationException("stop") }, s, { now }).refreshIfStale() }
        }
    }

    @Test fun emptyResultBacksOffFiveMinutes() =
        runBlocking {
            var t = now
            var calls = 0
            val r =
                TopSymbolsRefresher({
                    calls++
                    emptyList()
                }, settings(), { t })
            r.refreshIfStale()
            t += 4 * 60_000L
            r.refreshIfStale()
            assertEquals(1, calls)
            t += 2 * 60_000L
            r.refreshIfStale()
            assertEquals(2, calls)
        }

    @Test fun failureBacksOffFiveMinutes() =
        runBlocking {
            var t = now
            var calls = 0
            val r =
                TopSymbolsRefresher({
                    calls++
                    throw IOException("down")
                }, settings(), { t })
            r.refreshIfStale()
            t += 60_000L
            r.refreshIfStale()
            assertEquals(1, calls)
        }
}
