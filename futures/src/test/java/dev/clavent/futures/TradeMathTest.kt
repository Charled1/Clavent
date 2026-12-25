package dev.clavent.futures

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sqrt

class TradeMathTest {
    private val p = Position("a", Kind.PAPER, null, "BTC", Side.LONG, 100.0, 2.0, 90.0, 120.0, 1, 1, contextId = "A", setup = "x")

    @Test fun usesOnlyPricesWhileOpenAndKeepsTheOriginalScale() {
        val open = PaperEngine.advance(p, listOf(Candle(1, 100.0, 130.0, 70.0, 105.0, 1.0)), 0.0)
        assertEquals(Excursion(0.0, 0.5), open.excursion)
        val moved = open.copy(stop = 101.0, originalQty = 2.0, initialRisk = 20.0, qty = 0.5)
        val closed = PaperEngine.advance(moved, listOf(Candle(2, 105.0, 150.0, 80.0, 120.0, 1.0)), 0.0)
        assertEquals(Excursion(0.0, 0.5), closed.excursion)
        assertEquals(Excursion(0.5, 1.0), p.copy(side = Side.SHORT).observe(105.0).observe(90.0).excursion)
        assertNull(p.copy(kind = Kind.REAL).observe(110.0).excursion)
        assertNull(p.observe(Double.NaN).excursion)
        assertNull(Json.decodeFromString(Position.serializer(), Json.encodeToString(Position.serializer(), p)).excursion)
    }

    private fun trade(
        i: Int,
        r: Double,
    ) = p.copy(id = "$i", closedAt = 10L + i, r = r, pnl = r)

    @Test fun isolatesComparableDecisionsAndHandlesMissingSamples() {
        val win = trade(1, 2.0).observeBeforeClose()
        val rows =
            listOf(
                win,
                win,
                trade(2, -1.0),
                trade(3, 0.0),
                trade(4, -99.0).copy(reconciliationUnknown = true),
                trade(5, -9.0).copy(portfolio = 5),
                trade(6, -9.0).copy(contextId = "B"),
                trade(7, -9.0).copy(closedAt = 99),
            )
        val report = TradeMath.forTrade(rows, win, 20)
        assertEquals(3, report.trades)
        assertEquals(0.4, report.bayesWinRate, 1e-9)
        assertEquals(2.0, report.profitFactor!!, 1e-9)
        assertEquals(1.0, report.expectedShortfall95R, 1e-9)
        assertEquals(1.0 / sqrt(3.0), report.sortino!!, 1e-9)
        assertEquals(1, report.observed)
        assertNull(report.quarterKelly)
        assertNull(TradeMath.forTrade(listOf(win), win, 20).profitFactor)
    }

    private fun Position.observeBeforeClose() = copy(closedAt = null).observe(95.0).observe(110.0).copy(closedAt = closedAt)

    @Test fun enoughEvidenceForDistancesAndKelly() {
        val rows = (1..40).map { trade(it, if (it % 2 == 0) 2.0 else -1.0).observeBeforeClose() }
        val report = TradeMath.forTrade(rows, p, 100)
        assertEquals(0.0625, report.quarterKelly!!, 1e-9)
        assertEquals(0.5, report.winnerMaeP90R!!, 1e-9)
        assertEquals(1.0, report.medianMfeR!!, 1e-9)
    }
}
