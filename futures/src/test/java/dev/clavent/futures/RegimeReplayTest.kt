package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegimeReplayTest {
    private val step = Timeframe.H1.millis
    private val bars =
        List(62) { i ->
            val price = 100.0 + i
            Candle(i * step, price, price + 1, price - 1, price + 0.5, 1.0)
        }

    @Test fun ignoresFormingCandleAndUsesNextOpenWithoutOverlapping() {
        val changed = bars + bars.last().copy(openTime = 62 * step, close = 0.01)
        val result = requireNotNull(RegimeReplay.study(changed, Timeframe.H1, 62 * step))
        assertEquals(Trend.UP, result.trend)
        assertEquals(10, result.positive)
        assertEquals(10, result.returns.size)
        assertEquals((125.5 / 122 - 1) * 100, result.returns.first(), 1e-8)
    }

    @Test fun comparesTheSameExitAndChargesBothSides() {
        val replay = requireNotNull(RegimeReplay.study(bars, Timeframe.H1, 62 * step))
        val long = requireNotNull(replay.scenario(Side.LONG, 0.001))
        val short = requireNotNull(replay.scenario(Side.SHORT, 0.001))

        fun expected(
            delay: Int,
            sign: Int,
        ) = (22..58 step 4).map {
            val entry = bars[it + delay].open
            val exit = bars[it + 3].close
            ((exit - entry) * sign - (exit + entry) * 0.001) / entry * 100
        }.average()
        assertEquals(expected(0, 1), long.average, 1e-9)
        assertEquals(expected(1, 1), long.delayedAverage, 1e-9)
        assertEquals(expected(0, -1), short.average, 1e-9)
        assertEquals(10, long.positive)
        assertEquals(0, short.positive)
        assertEquals(10, replay.scenario(Side.LONG, 0.05)?.erased)
        assertNull(replay.scenario(Side.SHORT, Double.NaN))
        assertNull(RegimeReplay.study(bars.take(38), Timeframe.H1, 38 * step)!!.scenario(Side.LONG, 0.001))
    }

    @Test fun rejectsStaleBrokenAndShortSeries() {
        assertNull(RegimeReplay.study(bars, Timeframe.H1, 63 * step))
        assertNull(RegimeReplay.study(bars.take(20) + bars.drop(21), Timeframe.H1, 62 * step))
        assertNull(RegimeReplay.study(bars.takeLast(21), Timeframe.H1, 62 * step))
    }
}
