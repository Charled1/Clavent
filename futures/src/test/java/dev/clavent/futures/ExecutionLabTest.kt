package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionLabTest {
    private val hour = Timeframe.H1.millis
    private val bar = Candle(0, 100.0, 101.0, 99.0, 100.0, 5000.0)
    private val trade = StrategyTrade("S", "ABC", Side.LONG, hour, 100.0, 99.0, 102.0, 1.8, 2 * hour, 102.0, StrategyExit.TARGET)

    @Test fun bookWalkUsesAvailableSizeAndDoesNotInventLiquidity() {
        val quote = ExecutionLab.quote("ABC", 1, 1000.0, listOf(99.0 to 3.0), listOf(101.0 to 4.0, 102.0 to 8.0), -0.3)
        assertEquals(101.6, quote.buy.averagePrice, 1e-9)
        assertEquals(1.0, quote.buy.filledShare, 0.0)
        assertEquals(0.3, quote.sell.filledShare, 1e-9)
        assertEquals(200.0, quote.spreadBps, 1e-9)
    }

    @Test(expected = BinanceError.BadData::class)
    fun crossedBooksFailClosed() {
        ExecutionLab.quote("ABC", 1, 1000.0, listOf(102.0 to 3.0), listOf(101.0 to 1.0), null)
    }

    @Test fun scenariosIgnoreLaterVolumeAndAccountForUnfilledCapital() {
        fun simulate(volume: Double) =
            ExecutionLab.scenarios(
                listOf(trade, trade.copy(exitAt = null)),
                listOf(Bars("ABC", listOf(bar, bar.copy(openTime = hour, volume = volume)), Timeframe.H1)),
                0.001,
            )
        val rows = simulate(0.0)
        assertEquals(rows, simulate(1e9))
        val base = rows.first()
        assertEquals(1, base.partial)
        assertEquals(0.5, base.avgFilledShare, 1e-9)
        assertEquals(1.0 - base.frictionR - base.fundingR - base.commissionR, base.avgNetRPerAttempt, 1e-9)
        assertTrue(rows.last().worstR < 0)
    }

    @Test fun reproducibleOutagesMissSomeEntriesOnDailyBars() {
        val bars = Bars("ABC", (0..100).map { bar.copy(openTime = it * hour * 24) }, Timeframe.D1)
        val trades = bars.time.drop(1).map { trade.copy(entryAt = it, exitAt = it + hour) }
        val outage = ExecutionLab.scenarios(trades, listOf(bars), 0.001)[1]
        assertTrue(outage.missed in 1..99)
        assertEquals(outage, ExecutionLab.scenarios(trades, listOf(bars), 0.001)[1])
    }

    @Test fun comparesOnlyExactClosedSignalsFromThisAccount() {
        val proposal =
            Proposal(
                "p", Source.SCAN, "ABC", Side.LONG, 100.0, 99.0, 102.0, 99.0, "s", "", emptyList(), emptyMap(),
                emptyList(), hour, 2 * hour, GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.APPROVED,
                contextId = "A", strategyId = "S", signalId = trade.id,
            )
        val real =
            Position(
                "a", Kind.REAL, "p", "ABC", Side.LONG, 100.0, 1.0, 99.0, 102.0, hour, hour,
                closedAt = 2 * hour, pnl = 1.5, r = 1.5, contextId = "A",
            )
        val rows = listOf(real.copy(contextId = "B", r = -10.0), real.copy(reconciliationUnknown = true), real, real)
        val gap = ExecutionLab.gap(listOf(trade), rows, listOf(proposal), "A")!!
        assertEquals(1, gap.pairs)
        assertEquals(-0.3, gap.differenceR, 1e-9)
        assertNull(ExecutionLab.gap(listOf(trade.copy(entryAt = 0)), rows, listOf(proposal), "A"))
    }

    @Test fun timeLimitStartsAtFillAndNeedsFreshPrice() {
        val p = Position("p", Kind.PAPER, null, "ABC", Side.LONG, 100.0, 1.0, 99.0, 102.0, hour, hour, maxHoldMs = hour)
        assertNull(p.timeExit(2 * hour - 1))
        assertNull(p.copy(pendingUntil = 3 * hour).timeExit(2 * hour))
        assertEquals(p, PaperEngine.manage(p, listOf(bar), 2 * hour, 0.001))
        val result = PaperEngine.manage(p, listOf(bar.copy(openTime = 2 * hour)), 2 * hour, 0.001)
        assertEquals(ExitReason.TIME, result.exitReason)
    }
}
