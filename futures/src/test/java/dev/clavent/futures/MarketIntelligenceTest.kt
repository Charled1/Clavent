package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketIntelligenceTest {
    private val hour = Timeframe.H1.millis
    private val now = 24 * hour
    private val bars = (0..24).map { Candle(it * hour, 100.0, 110.0, 99.0, 102.0, 10.0, 7.0) }

    private fun read(rows: List<Candle> = bars) =
        MarketIntelligence.reading(
            "BTCUSDT", Timeframe.H1, rows, now,
            listOf(now to 110.0, now - hour to 100.0, now + hour to 500.0), 0.3, null, null, null, 0.5,
        )

    @Test fun ignoresFutureInterestAndFormingVolume() {
        val row = read(bars.dropLast(1) + bars.last().copy(takerBuy = 0.0))
        assertEquals(80.0, row.cvd20!!, 1e-8)
        assertEquals(10.0, row.interestChange1hPct!!, 1e-8)
        assertNull(read(bars.filterNot { it.openTime == 10 * hour }).cvd20)
        assertNull(read(bars.map { it.copy(takerBuy = 11.0) }).cvd20)
    }

    @Test fun missingVolumeIsUnknownEvenUnderNegation() {
        val rule = StrategyLanguage.parse("not (cvd(2) < 0)")
        val rows = bars.mapIndexed { i, c -> if (i == 2) c.copy(takerBuy = null) else c }
        val signal = rule.signals(Bars("BTCUSDT", rows, Timeframe.H1), null)
        assertFalse(signal[0])
        assertTrue(signal[1])
        assertFalse(signal[2])
        assertFalse(signal[3])
        assertTrue(signal[4])
    }

    @Test fun streamBreaksAndDuplicatesCannotInflateObservedTotals() {
        val tape = LiquidationTape()
        assertNull(tape.read("BTCUSDT", now))
        tape.reset(now - 120000)

        fun send(
            side: String,
            type: Int,
        ) {
            tape.accept("""{"e":"forceOrder","st":$type,"o":{"s":"BTCUSDT","S":"$side","T":$now,"ap":"100","z":"2","q":"8"}}""", now)
        }
        repeat(2) { send("SELL", 1) }
        send("BUY", 2)
        tape.accept("""{"e":"forceOrder","E":$now,"o":{"s":"BTCUSDT","S":"BUY","T":$now,"ap":"100","z":"2","st":2}}""", now)
        tape.accept("bad payload", now)
        assertEquals(Liquidations(120000L, 1, 200.0, 0.0), tape.read("BTCUSDT", now))
        tape.accept("""{"e":"forceOrder","E":$now,"o":{"s":"BTCUSDT","S":"BUY","T":$now,"ap":"100","z":"2","st":1}}""", now)
        assertEquals(Liquidations(120000L, 2, 200.0, 200.0), tape.read("BTCUSDT", now))
        assertEquals(0, tape.read("BTCUSDT", now + hour)!!.snapshots)
        tape.reset(null)
        assertNull(tape.read("BTCUSDT", now))
    }

    @Test fun comparesFirstSampleOnlyWithNextFullClosedHour() {
        val row = read()
        val samples = listOf(row, row.copy(at = now + 60, cvd20 = -10.0))
        val candles = listOf(bars.last().copy(close = 50.0), bars.last().copy(openTime = now + hour))
        val early = MarketIntelligence.evaluate(samples, candles, now + 2 * hour - 1)
        assertEquals(0, early.getValue("cvd20").positiveN)
        val result = MarketIntelligence.evaluate(samples, candles, now + 2 * hour)
        val cvd = result.getValue("cvd20")
        assertEquals(1, cvd.positiveN)
        assertEquals(2.0, cvd.positiveAvgPct!!, 1e-8)
        assertNull(cvd.negativeAvgPct)
        assertEquals(0, result.getValue("imbalance10").negativeN)
    }

    @Test fun publicGlobalRequestHasNoCredentialsAndExpires() {
        var calls = 0
        val feed =
            GlobalMarketFeed(
                object : Http {
                    override fun request(
                        method: String,
                        url: String,
                        headers: Map<String, String>,
                        body: String?,
                    ): HttpResponse {
                        calls++
                        assertTrue(headers.isEmpty())
                        assertNull(body)
                        assertEquals("https://api.coinpaprika.com/v1/global", url)
                        return HttpResponse(200, """{"last_updated":86400,"bitcoin_dominance_percentage":55,"market_cap_change_24h":-2}""")
                    }
                },
            )
        assertEquals(55.0, feed.current(now)!!.btcDominancePct, 0.0)
        assertEquals(-2.0, feed.current(now + 1000)!!.marketCapChange24hPct, 0.0)
        assertEquals(1, calls)
        assertNull(feed.current(now + hour + 1))
    }

    @Test fun attachesOnlyToTheActiveCandidate() {
        val entries = ScanEntries()
        entries.begin("scan", Candidate("BTCUSDT", Side.LONG, ""))
        entries.observe("scan", read())
        entries.observe("scan", read().copy(symbol = "OTHER"))
        assertEquals(read(), entries.finish("scan"))
        entries.observe("scan", read())
        assertNull(entries.finish("scan"))
    }
}
