package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyDiagnosticsTest {
    private val day = 86_400_000L

    private fun trades(
        n: Int,
        result: (Int) -> Double,
    ) = List(n) {
        StrategyTrade("s", "X", Side.LONG, it * day, 10.0, 9.0, 12.0, result(it), it * day + 1)
    }

    @Test fun samplingKeepsCoinsTogetherAndExcludesUnknownOutcomes() {
        val losses = trades(20) { -1.0 }
        val stress = StrategyDiagnostics.stress(losses)!!
        assertEquals(20, stress.losingStreak95Days)
        assertEquals(1.0, stress.losingShare, 0.0)
        assertEquals(20.0, stress.drawdown95R, 0.0)
        assertNull(StrategyDiagnostics.stress(losses.take(9)))
        val offsets = losses.map { it.copy(symbol = "Y", r = 1.0) }
        val unknown = losses.map { it.copy(reason = StrategyExit.UNKNOWN) }
        assertEquals(0.0, StrategyDiagnostics.stress(losses + offsets + unknown)!!.drawdown95R, 0.0)
        assertEquals(stress, StrategyDiagnostics.stress(losses))
    }

    @Test fun forwardSelectionCannotSeeTheNextPeriod() {
        val fixed = trades(50) { 0.1 }
        val adaptive = trades(50) { if (it < 20) 1.0 else -3.0 }
        val folds = StrategyDiagnostics.forward(fixed, adaptive, 0, 50 * day)
        assertEquals(listOf(true, false, false), folds.map { it.adaptive })
        assertEquals(-30.0, folds.first().totalR, 1e-9)
        assertEquals(30, folds.sumOf { it.trades })
        val crossing = adaptive.map { if (it.entryAt < 20 * day) it.copy(exitAt = 21 * day) else it }
        assertTrue(StrategyDiagnostics.forward(fixed, crossing, 0, 50 * day).none { it.from == 20 * day })
    }

    @Test fun correlationsAlignByTimestampAndIgnoreFlatSeries() {
        fun bars(
            name: String,
            sign: Int,
            offset: Int,
        ): Bars {
            var price = 100.0
            val rows =
                List(60) {
                    price *= 1 + sign * ((it + offset) % 3 - 1) * 0.01
                    Candle((it + offset) * day, price, price, price, price, 1.0)
                }
            return Bars(name, rows, Timeframe.D1)
        }
        val markets = listOf(bars("A", 1, 0), bars("B", -1, 5), bars("C", 0, 0))
        val pair = StrategyDiagnostics.links(markets, 0, 50 * day).single()
        assertEquals(44, pair.bars)
        assertEquals(-1.0, pair.correlation, 1e-9)
        assertTrue(StrategyDiagnostics.links(markets, 0, 30 * day).isEmpty())
    }

    @Test fun ratingNeedsEnoughDataAndRewardsStableResults() {
        val rows = trades(50) { if (it % 3 == 0) 0.4 else 1.0 }
        val score = StrategyScore.of(rows)
        val stress = StrategyDiagnostics.stress(rows)
        val good = StrategyDiagnostics.rate(score, List(3) { score }, stress)!!
        assertTrue(good in 75..100)
        assertNull(StrategyDiagnostics.rate(score.copy(trades = 10), listOf(score), stress))
        assertEquals(good - 25, StrategyDiagnostics.rate(score, List(3) { StrategyScore.NONE }, stress))
    }
}
