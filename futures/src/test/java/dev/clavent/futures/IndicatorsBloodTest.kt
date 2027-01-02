package dev.clavent.futures

import dev.clavent.brain.ChartGeometry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.random.Random

/** The order gate reads these numbers, so Blood must give the very same bits as the Kotlin rules. */
class IndicatorsBloodTest {
    @Test fun `blood matches the kotlin rules bit for bit`() {
        assumeTrue(ChartGeometry.nativeReady)
        val random = Random(50)
        for (size in listOf(0, 1, 13, 14, 15, 25, 26, 33, 34, 35, 300, 1500)) {
            for (scale in listOf(0.00001234, 1.0, 68_000.0)) {
                var price = scale
                val candles =
                    List(size) { i ->
                        val open = price
                        // Some candles do not move at all: the RSI's zero cases.
                        if (i % 11 != 0) price *= 1 + (random.nextDouble() - 0.5) / 50
                        Candle(i * 60_000L, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 1.0)
                    }
                val closes = candles.map { it.close }
                for (n in listOf(1, 9, 14, 20)) {
                    assertEquals("ema $size/$n", IndicatorRules.ema(closes, n), Indicators.ema(closes, n))
                    assertEquals("rsi $size/$n", IndicatorRules.rsi(closes, n), Indicators.rsi(closes, n))
                    assertEquals("atr $size/$n", IndicatorRules.atr(candles, n), Indicators.atr(candles, n))
                }
                assertEquals("macd $size", IndicatorRules.macd(closes), Indicators.macd(closes))
            }
        }
    }

    @Test fun `a price that is not a number takes the kotlin road`() {
        val closes = List(40) { if (it == 20) Double.NaN else 5.0 }
        assertEquals(IndicatorRules.ema(closes, 9), Indicators.ema(closes, 9))
    }
}
