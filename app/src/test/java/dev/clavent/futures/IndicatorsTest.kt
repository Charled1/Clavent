package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorsTest {
    private fun candle(
        i: Int,
        close: Double,
        high: Double = close + 1,
        low: Double = close - 1,
        tf: Timeframe = Timeframe.H1,
    ) = Candle(i * tf.millis, close, high, low, close, 1.0)

    @Test fun `rsi matches the Wilder reference`() {
        val c =
            listOf(
                44.3389, 44.0902, 44.1497, 43.6124, 44.3278, 44.8264, 45.0955, 45.4245,
                45.8433, 46.0826, 45.8931, 46.0328, 45.6140, 46.2820, 46.2820,
            )
        val rsi = Indicators.rsi(c, 14)
        assertEquals(15, rsi.size)
        assertEquals(70.53, rsi[14]!!, 0.05)
        assertNull(rsi[13])
    }

    @Test fun `rsi is 100 on only gains and 0 on only losses`() {
        val up = (1..20).map { it.toDouble() }
        assertEquals(100.0, Indicators.rsi(up).last()!!, 1e-9)
        assertEquals(0.0, Indicators.rsi(up.reversed()).last()!!, 1e-9)
    }

    @Test fun `ema of a constant series is the constant`() {
        val ema = Indicators.ema(List(30) { 5.0 }, 20)
        assertNull(ema[18])
        for (i in 19 until 30) assertEquals(5.0, ema[i]!!, 1e-12)
    }

    @Test fun `macd of a constant series is zero`() {
        val m = Indicators.macd(List(60) { 7.0 }).last()!!
        assertEquals(0.0, m.macd, 1e-9)
        assertEquals(0.0, m.signal, 1e-9)
        assertEquals(0.0, m.hist, 1e-9)
    }

    @Test fun `atr of equal-range candles is the range`() {
        val c = List(30) { candle(it, 100.0) }
        assertEquals(2.0, Indicators.atr(c, 14).last()!!, 1e-9)
    }

    @Test fun `extreme wick is the highest high for short and lowest low for long over 12 hours`() {
        val c = List(20) { candle(it, 100.0) }.toMutableList()
        c[5] = candle(5, 100.0, high = 150.0, low = 50.0) // older than 12 candles: ignored
        c[15] = candle(15, 100.0, high = 120.0, low = 90.0)
        c[17] = candle(17, 100.0, high = 110.0, low = 80.0)
        assertEquals(120.0, Indicators.extremeWick(c, Side.SHORT), 1e-9)
        assertEquals(80.0, Indicators.extremeWick(c, Side.LONG), 1e-9)
    }

    @Test fun `trend is UP when last 4h close is above a rising EMA20`() {
        val up = List(40) { candle(it, 100.0 + it, tf = Timeframe.H4) }
        assertEquals(Trend.UP, Indicators.trend4h(up))
        val down = List(40) { candle(it, 200.0 - it, tf = Timeframe.H4) }
        assertEquals(Trend.DOWN, Indicators.trend4h(down))
        val flat = List(40) { candle(it, 100.0, tf = Timeframe.H4) }
        assertEquals(Trend.FLAT, Indicators.trend4h(flat))
    }

    @Test fun `missing indicator data yields nulls not exceptions`() {
        val c = List(5) { candle(it, 100.0) }
        assertTrue(Indicators.atr(c, 14).all { it == null })
        assertTrue(Indicators.rsi(c.map { it.close }).all { it == null })
        assertEquals(Trend.FLAT, Indicators.trend4h(c))
    }
}
