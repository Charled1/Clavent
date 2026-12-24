package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs
import kotlin.random.Random

/** ADR-0103: every number the Vadeli screens draw comes from here, and agrees with what the app would really do. */
class ScreenMathTest {
    private val hour = Timeframe.H1.millis
    private val fee = 0.001
    private val plan = PositionPlan(0.4, 0.7, 0.5, 2.0, 3, 24 * 60, fundingBps8h = 0.0)

    private fun open(
        symbol: String = "SOLUSDT",
        side: Side = Side.LONG,
        kind: Kind = Kind.PAPER,
        management: PositionPlan? = plan,
    ): Position {
        val d = if (side == Side.LONG) 1 else -1
        return Position("p-$symbol", kind, "x-$symbol", symbol, side, 100.0, 2.0, 100.0 - 5 * d, 100.0 + 20 * d, hour, hour, management = management)
    }

    private fun closed(
        n: Int,
        r: Double,
        openedAt: Long = n * 6 * hour,
        kind: Kind = Kind.PAPER,
    ) = Position(
        "c$n", kind, "x$n", "SOLUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, openedAt, openedAt, closedAt = openedAt + hour, exit = 100 + r * 5,
        exitReason = ExitReason.TP, pnl = r * 5, r = r, setup = "geri çekilme", contextId = "ctx", initialRisk = 5.0,
    )

    @Test fun `the plan played on the screen earns what the gate counted on`() {
        for (side in Side.entries) {
            val p = open(side = side)
            val end = PlanPlay(p, p.entry, fee).to(p.tp)
            assertEquals(PlayEnd.TARGET, end.end)
            assertEquals(2, end.step)
            assertEquals(p.qty * plan.bestCase(p.entry, p.tp, side, fee), end.banked, 1e-9)
        }
    }

    @Test fun `the stop never moves back and the worst case only improves on the way up`() {
        val p = open()
        val play = PlanPlay(p, 100.0, fee, atr = 1.0)
        var stop = 0.0
        var worst = -1e9
        for (i in 0..200) {
            val s = play.to(100.0 + i * 0.1)
            assertTrue(s.stop >= stop)
            assertTrue(play.worst(s) >= worst - 1e-9)
            stop = s.stop
            worst = play.worst(s)
        }
        assertTrue("after the first sale nothing can be lost", play.worst(play.to(108.0)) > 0)
        assertEquals(95.0, play.to(107.9).stop, 0.0)
        assertEquals("the stop follows two hourly ranges behind", 113.0, play.to(115.0).stop, 1e-9)
    }

    @Test fun `below the stop nothing more is lost, unless the price jumps over it`() {
        val play = PlanPlay(open(), 100.0, fee)
        val stopped = play.to(80.0)
        assertEquals(PlayEnd.STOP, stopped.end)
        assertEquals(play.worst(play.start), stopped.banked, 1e-9)
        assertTrue(play.to(80.0, gap = true).banked < stopped.banked - 25)
        assertEquals(-play.worst(play.start) + play.result(play.start, 100.0), play.risk, 1e-9)
    }

    @Test fun `a real trade pays its entry commission once`() {
        val p = open(kind = Kind.REAL, management = null)
        val before = PlanPlay(p, 100.0, fee)
        val after = PlanPlay(p.copy(commissionNet = -0.1, realizedPnl = -0.1), 100.0, fee)
        assertEquals(before.result(before.start, 100.0), after.result(after.start, 100.0), 1e-9)
    }

    @Test fun `the day shows the same room as the gate`() {
        val account =
            AccountState(
                980.0, 1_000.0, 1, 0, null, 1, 0, emptySet(), openRisk = 12.0,
                openBets = listOf(OpenBet("SOLUSDT", Side.LONG, 7.0), OpenBet("ETHUSDT", Side.LONG, 5.0)),
            )
        val rules = RuleSet()
        val day = DayRisk.of(account, rules)!!
        assertEquals(OrderGate.dailyRoom(account, rules)!!, day.free, 1e-9)
        assertEquals(20.0, day.lost, 1e-9)
        assertEquals(-32.0, day.worst, 1e-9)
        assertNull(DayRisk.of(account.copy(dayStartEquity = null), rules))
        assertNull(DayRisk.of(null, rules))
        val gain = DayRisk.of(account.copy(equity = 1_040.0), rules)!!
        assertEquals("a gain does not widen the limit", OrderGate.dailyRoom(account.copy(equity = 1_040.0), rules)!!, gain.free, 1e-9)
    }

    /** Hourly candles whose moves are [beta] times Bitcoin's plus [own] noise. */
    private fun market(own: Double): List<Bars> {
        val random = Random(7)
        val btc = List(168) { (random.nextDouble() - 0.5) * 0.01 }

        fun bars(
            symbol: String,
            moves: List<Double>,
        ): Bars {
            var price = 100.0
            return Bars(
                symbol,
                moves.mapIndexed { i, m ->
                    val from = price
                    price *= 1 + m
                    Candle((i + 1) * hour, from, maxOf(from, price), minOf(from, price), price, 1.0)
                },
                Timeframe.H1,
            )
        }

        fun coin(symbol: String) = bars(symbol, btc.map { 1.5 * it + (random.nextDouble() - 0.5) * own })
        return listOf(bars(Moves.BITCOIN, btc), coin("SOLUSDT"), coin("ETHUSDT"), coin("XRPUSDT"))
    }

    private fun plays() = listOf("SOLUSDT", "ETHUSDT", "XRPUSDT").map { PlanPlay(open(it), 100.0, fee) }

    @Test fun `coins that move together count as one idea and those that do not as many`() {
        val same = Moves.of(market(own = 0.0001))
        val apart = Moves.of(market(own = 0.5))
        assertEquals(1.0, Together.ideas(plays(), same)!!, 0.01)
        assertTrue(Together.ideas(plays(), apart)!! > 2.5)
        assertEquals(1.5, same.bitcoin.getValue("SOLUSDT"), 0.02)
        assertNull("a coin without candles has no share", Together.ideas(plays() + PlanPlay(open("NEWUSDT"), 100.0, fee), same))
    }

    @Test fun `a trade the other way takes risk away`() {
        val same = Moves.of(market(own = 0.0001))
        val hedge = plays().take(1) + PlanPlay(open("ETHUSDT", Side.SHORT), 100.0, fee)
        assertEquals(2.0, Together.ideas(hedge, same)!!, 1e-9)
    }

    @Test fun `a fall of Bitcoin stops every trade at its stop, and a jump costs more`() {
        val moves = Moves.of(market(own = 0.0001))
        val calm = Together.shock(plays(), moves, -8.0, gap = false).map { it!! }
        val jump = Together.shock(plays(), moves, -8.0, gap = true).map { it!! }
        plays().zip(calm).forEach { (t, v) -> assertEquals(-t.risk, v, 1e-9) }
        assertTrue(jump.sum() < calm.sum() * 1.5)
        assertEquals(0.0, Together.shock(plays(), moves, 0.0, gap = false).sumOf { it!! }, 1e-9)
    }

    @Test fun `linked trades are stopped together far more often than separate ones`() {
        val moves = Moves.of(market(own = 0.004))
        val held = plays().map { PlanPlay(it.position.copy(stop = 98.0), 100.0, fee) }
        val linked = Together.nextDay(held, moves)!!
        val apart = Together.nextDay(held, moves, apart = true)!!
        assertTrue("${linked.allStopped} and ${apart.allStopped}", linked.allStopped > 2 * apart.allStopped)
        assertTrue(linked.badDay <= linked.badBelow && linked.badBelow < 0)
        assertEquals("the same question gets the same answer", linked.badDay, Together.nextDay(held, moves)!!.badDay, 0.0)
    }

    @Test fun `many tries make a good result ordinary`() {
        val random = Random(3)
        val rs = List(60) { (if (random.nextDouble() < 0.5) 1.5 else -1.0) }
        val spread = Spread.of(rs)!!
        assertTrue(Luck.chance(spread, 1) < Luck.chance(spread, 30))
        assertTrue(Luck.edge(rs, 60, 1) < Luck.edge(rs, 60, 30))
        assertEquals(0.975, Luck.below(1.96), 0.0005)
        assertEquals(1.96, Luck.width(0.95), 0.01)
        assertNull(Luck.needed(List(20) { if (it % 2 == 0) 1.0 else -1.0 }, 1))
        assertNull(Spread.of(listOf(1.0, 2.0)))
    }

    @Test fun `more risk per trade reaches the total limit more often`() {
        val low = Luck.ruin(1.0, 15.0)
        val high = Luck.ruin(2.0, 15.0)
        assertTrue("$low $high", high > low + 0.1)
        assertEquals(0.0, Luck.ruin(0.0, 15.0), 0.0)
    }

    private fun proposal(id: String) =
        Proposal(
            id, Source.SCAN, "SOLUSDT", Side.LONG, 100.0, 95.0, 110.0, 95.0, "Geri çekilme", "", emptyList(), emptyMap(), emptyList(), 0L, 1L,
            GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.OPEN, contextId = "ctx",
        )

    @Test fun `similar trades give their costs back when they are not counted`() {
        val rows = (1..12).map { closed(it, if (it % 3 == 0) -1.1 else 0.9) }
        val missed = proposal("x4").copy(status = ProposalStatus.EXPIRED, pendingUntil = 5L)
        val alike = Alike.of(proposal("new"), rows, listOf(missed), 0L, fee)
        assertEquals(12, alike.size)
        assertEquals(1, alike.count { it.unfilled })
        val all = Alike.results(alike, Counted())
        assertEquals("what a real order would have missed is left out", 11, all.size)
        val free = Alike.results(alike, Counted(commission = false, unfilled = false))
        assertEquals(12, free.size)
        assertTrue(free.average() > Alike.results(alike, Counted(unfilled = false)).average())
        val trusting = Alike.belief(all, 0)!!
        val doubting = Alike.belief(all, 100)!!
        assertTrue(doubting.gains < trusting.gains && abs(doubting.avg) < abs(trusting.avg))
        assertNull(Alike.belief(all.take(3), 0))
    }

    @Test fun `a change is judged by the trades on both sides of it`() {
        val rows = (1..40).map { closed(it, if (it <= 20) (if (it % 2 == 0) -1.0 else 0.4) else (if (it % 2 == 0) 1.0 else 0.6)) }
        val change = RuleChange(20 * 6 * hour + 1, "R6", 2.0, 1.0, "agent", "", id = "a", ruleKey = "R6")
        val story = ChangeStory.of(change, listOf(change), rows, "ctx")
        assertEquals(20, story.before.size)
        assertEquals(20, story.after.size)
        assertTrue(story.better!! > 0.99)
        val next = change.copy(id = "b", at = 30 * 6 * hour + 1)
        assertEquals("the next change ends its time", 10, ChangeStory.of(change, listOf(next, change), rows, "ctx").after.size)
        assertNull(ChangeStory.of(change, listOf(change), rows.take(22), "ctx").better)
    }

    @Test fun `the day's costs add up to what was left`() {
        val day = LocalDate.of(2026, 12, 22)
        val at = DailyReportBuilder.startOf(day) + hour
        val rows =
            listOf(
                closed(1, 0.8, at, Kind.REAL).copy(commissionNet = -0.3, fundingNet = -0.1),
                closed(2, -1.0, at + hour, Kind.REAL).copy(commissionNet = -0.2, exitReason = ExitReason.STOP),
                closed(3, 0.2, at + 2 * hour, Kind.REAL).copy(exitReason = ExitReason.MANUAL),
                closed(4, 3.0, at),
            )
        val data = DailyReportData(ReportAccount("ctx", false), rows, emptyList(), emptyList(), emptyList(), emptyList())
        val report = DailyReportBuilder.build(data, day, 0L, null, at + 10 * hour)!!
        val story = DayStory.of(report, rows)!!
        assertEquals(Kind.REAL, story.kind)
        assertEquals(3, story.trades.size)
        assertEquals(listOf(null, null, OffPlan.BY_HAND), story.trades.map { it.off })
        val m = story.money
        assertEquals(m.net, m.moved + m.costs, 1e-9)
        assertTrue(m.costs < 0)
        assertNotNull(m.commission)
    }
}
