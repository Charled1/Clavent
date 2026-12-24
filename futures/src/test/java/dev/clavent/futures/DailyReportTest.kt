package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DailyReportTest {
    private val day = LocalDate.parse("2026-12-19")
    private val start = DailyReportBuilder.startOf(day)
    private val hour = 3_600_000L
    private val positions = mutableListOf<Position>()
    private val proposals = mutableListOf<Proposal>()
    private val journal = mutableListOf<JournalLine>()
    private val strategies = mutableListOf<Strategy>()
    private val strategyTrades = mutableListOf<StrategyTrade>()

    @Suppress("LongParameterList") // Every test names only what it is about.
    private fun trade(
        id: String,
        kind: Kind = Kind.PAPER,
        pnl: Double? = 10.0,
        r: Double? = pnl?.div(5.0),
        opened: Long = start + hour,
        closed: Long? = opened + hour,
        setup: String = "trend",
        symbol: String = id,
    ) = Position(
        id, kind, null, symbol, Side.LONG, 100.0, 1.0, 95.0, 110.0, opened, opened,
        closedAt = closed, pnl = pnl, r = r, setup = setup, contextId = "A", originalQty = 1.0,
    )

    @Suppress("LongParameterList") // Every test names only what it is about.
    private fun idea(
        id: String,
        status: ProposalStatus = ProposalStatus.SKIPPED,
        at: Long = start + hour,
        blocks: List<Finding> = emptyList(),
        warnings: List<Finding> = emptyList(),
        symbol: String = id,
    ) = Proposal(
        id, Source.SCAN, symbol, Side.LONG, 100.0, 95.0, 110.0, 96.0, "trend", "", emptyList(), emptyMap(), emptyList(),
        at, at + hour, GateResult(blocks.isEmpty(), blocks, warnings, emptyList(), null), status, "A",
    )

    private fun ownClose(p: Position) =
        JournalLine("c", p.closedAt!!, JournalEvent.CLOSE, Kind.REAL, REAL_CLOSE_TEXT, p.id, contextId = "A")

    private val account = ReportAccount("A", demo = false)

    private fun data() = DailyReportData(account, positions, proposals, journal, strategies, strategyTrades)

    private fun report(
        day: LocalDate = this.day,
        previous: Hypothesis? = null,
        resetAt: Long = 0,
    ) = DailyReportBuilder.build(data(), day, paperResetAt = resetAt, previous = previous, now = start + 25 * hour)

    @Test fun `a day runs from midnight to midnight in Istanbul`() {
        assertEquals("2026-12-18T21:00:00Z", FuturesReadModel.iso(start))
        positions += trade("before", opened = start - 2 * hour, closed = start - 1)
        positions += trade("first", opened = start - hour, closed = start)
        positions += trade("last", closed = start + 24 * hour - 1)
        positions += trade("after", closed = start + 24 * hour)
        val paper = report()!!.sections.single()
        assertEquals(2, paper.closed)
        assertEquals(2, paper.opened)
        assertEquals(1, paper.openAtEnd)
    }

    @Test fun `real paper and experiment results never share a number and other accounts stay out`() {
        positions += trade("r", Kind.REAL, pnl = -5.0)
        positions += trade("p", pnl = 10.0)
        positions += trade("e", Kind.EXPERIMENT, pnl = 3.0)
        positions += trade("s", Kind.SHADOW, pnl = 99.0)
        positions += trade("other", Kind.REAL, pnl = 500.0).copy(contextId = "B")
        val sections = report()!!.sections
        assertEquals(listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT), sections.map { it.kind })
        assertEquals(listOf(-5.0, 10.0, 3.0), sections.map { it.net })
        assertEquals(1, sections.first().losses)
    }

    @Test fun `an unconfirmed result is counted and never treated as zero`() {
        positions += trade("u", Kind.REAL, pnl = null, r = null).copy(reconciliationUnknown = true)
        val real = report()!!.sections.single()
        assertEquals(1, real.unknown)
        assertEquals(0, real.closed)
        assertNull(real.net)
        assertNull(real.avgR)
        assertNull(real.costs.commission)
    }

    @Test fun `recorded estimated and missing costs stay apart`() {
        // 11:00 to 12:00 UTC crosses no funding time; 07:00 to 09:00 UTC crosses one.
        val calm = start + 14 * hour
        val crossing = start + 10 * hour
        positions += trade("binance", Kind.REAL, pnl = 9.0, opened = calm).copy(commissionNet = -0.8, fundingNet = -0.2)
        positions += trade("old", Kind.REAL, pnl = 9.0, opened = crossing, closed = crossing + 2 * hour)
        // The app sold at 110: gross 10, recorded entry fee 0.05, so the rest of the gap is its estimated closing fee.
        val own = trade("own", Kind.REAL, pnl = 9.85, opened = calm).copy(exit = 110.0, commissionNet = -0.05)
        positions += own
        journal += ownClose(own)
        val costs = report()!!.sections.single().costs
        assertEquals(-0.85, costs.commission!!, 1e-9)
        assertEquals(-0.10, costs.commissionEstimated!!, 1e-9)
        assertEquals(1, costs.commissionMissing)
        assertEquals(-0.2, costs.funding!!, 1e-9)
        assertEquals(1, costs.fundingMissing)
        assertNull(costs.fundingEstimated)
    }

    @Test fun `a partly sold trade the app closed has no derivable closing fee`() {
        val own = trade("own", Kind.REAL, pnl = 9.0).copy(exit = 110.0, commissionNet = -0.05, qty = 0.5)
        positions += own
        journal += ownClose(own)
        val costs = report()!!.sections.single().costs
        assertNull(costs.commissionEstimated)
        assertEquals(1, costs.commissionMissing)
    }

    @Test fun `virtual costs come from the stored simulation and say what is not modelled`() {
        val opened = start + 10 * hour
        val fill = PaperEngine.simulate(100.0, 110.0, 1.0, Side.LONG, 0.001)
        val plain = trade("plain", pnl = fill.pnl, opened = opened, closed = opened + 2 * hour).copy(exit = fill.exit)
        val plan = PositionPlan(0.3, 0.6, 0.3, 2.0, 3, 600, fundingBps8h = 4.0)
        val carry = plan.estimatedCarry(plain, plain.closedAt!!)
        positions += plain
        positions += plain.copy(id = "managed", symbol = "managed", management = plan, pnl = fill.pnl - carry)
        val costs = report()!!.sections.single().costs
        assertNull("a simulation has no exchange record", costs.commission)
        assertEquals(2 * (fill.pnl - 10.0), costs.commissionEstimated!!, 1e-9)
        assertTrue(carry > 0)
        assertEquals(-carry, costs.fundingEstimated!!, 1e-9)
        assertEquals("only the trade without a plan ignored funding", 1, costs.fundingMissing)
    }

    @Test fun `mistakes and needless trades are told apart`() {
        proposals += idea("warned", ProposalStatus.APPROVED, warnings = listOf(Finding("R1", "")))
        proposals += idea("slip", ProposalStatus.APPROVED)
        proposals += idea("broken", ProposalStatus.FAILED)
        positions += trade("deep", pnl = -7.0, r = -1.4)
        positions += trade("warned", pnl = -4.0, r = -0.8).copy(proposalId = "warned")
        positions +=
            trade("slip", Kind.REAL).copy(proposalId = "slip", entry = 100.2, stopKnown = false, planFailure = "no")
        positions += trade("first", pnl = -2.0, r = -0.4, symbol = "BTC", closed = start + 2 * hour)
        positions += trade("again", pnl = -3.0, r = -0.6, symbol = "BTC", opened = start + 2 * hour + 1)
        positions += trade("later", pnl = 3.0, symbol = "BTC", opened = start + 9 * hour)
        val thin = PaperEngine.simulate(100.0, 100.1, 1.0, Side.LONG, 0.001)
        positions += trade("thin", pnl = thin.pnl, r = -0.1).copy(exit = thin.exit)
        journal += JournalLine("l", start + hour, JournalEvent.LOSS_LIMIT, Kind.REAL, "", contextId = "A")

        val found = report()!!.findings.associateBy { it.type }
        assertEquals(DayFindingType.entries.toSet(), found.keys)
        assertTrue(found.values.all { it.count == 1 })
        assertEquals(listOf("BTC"), found.getValue(DayFindingType.QUICK_REENTRY).symbols)
        assertEquals(-3.0, found.getValue(DayFindingType.QUICK_REENTRY).net!!, 1e-9)
        assertNull("an order that never filled has no result", found.getValue(DayFindingType.ORDER_FAILED).net)
        val order = report()!!.findings.map { it.type.mistake }
        assertEquals("mistakes come first", order.sortedDescending(), order)
    }

    @Test fun `experiments and trades the gate refused are not blamed`() {
        positions += trade("x", Kind.EXPERIMENT, pnl = -9.0, r = -1.8)
        positions += trade("b", pnl = -9.0, r = -1.8).copy(ruleBlocked = true)
        val report = report()!!
        assertTrue(report.findings.isEmpty())
        val paper = report.sections.first { it.kind == Kind.PAPER }
        assertEquals(1, paper.refused)
        assertEquals(-9.0, paper.refusedNet!!, 0.0)
    }

    @Test fun `a setup weakens only with ten trades on each side`() {
        fun history(
            n: Int,
            r: Double,
            from: Long,
        ) = repeat(n) { positions += trade("$from-$it", pnl = r * 5, r = r, opened = start - from + it * 60_000L) }
        history(10, 0.5, 48 * hour)
        history(9, -0.5, 24 * hour)
        assertTrue(report()?.weakening.orEmpty().isEmpty())
        positions += trade("today", pnl = -2.5, r = -0.5)
        val report = report()!!
        val weak = report.weakening.single()
        assertEquals("trend", weak.name)
        assertEquals(0.5, weak.earlierR!!, 1e-9)
        assertEquals(-0.5, weak.recentR!!, 1e-9)
        assertEquals(HypothesisType.SETUP_LOSES, report.hypothesis.type)
        assertEquals(Kind.PAPER, report.hypothesis.kind)
        assertEquals("the claim is about tomorrow", start + 24 * hour, report.hypothesis.from)
        assertNull("a setup without a trade that day is not repeated", report(day.plusDays(1)))
    }

    @Test fun `a strategy the judge sent back that day is listed`() {
        val score = StrategyScore(30, 0.3, 0.5, 0.1, 3.0)
        strategies +=
            Strategy(
                "S1", "Gece kırılımı", "", "", StrategyPlan(Timeframe.H1, "close > 1", null, 1.5, 2.5, 36),
                listOf("BTCUSDT"), StrategyStatus.TRIAL, 1,
                StrategyExam(1, 3, 5, score, score, 0.0, emptyList(), emptyList()),
                listOf(StrategyStep(5, StrategyStepKind.PROVEN), StrategyStep(start + hour, StrategyStepKind.WEAKENED)),
            )
        val weak = report()!!.weakening.single()
        assertEquals(StrategyStepKind.WEAKENED, weak.step)
        assertNull(weak.kind)
        assertNull(report(day.plusDays(1)))
    }

    @Test fun `declined ideas count on the day their virtual trade ends`() {
        proposals += idea("win", at = start - 5 * hour)
        proposals += idea("loss", ProposalStatus.BLOCKED, blocks = listOf(Finding("R1", "")))
        proposals += idea("waiting")
        positions += trade("w", Kind.SHADOW, pnl = 8.0, symbol = "win").copy(proposalId = "win")
        positions += trade("l", pnl = -5.0, symbol = "loss").copy(proposalId = "loss", ruleBlocked = true)
        val report = report()!!
        assertEquals(2, report.missed!!.total.trades)
        assertEquals(1, report.missed!!.total.missedWins)
        assertEquals(1, report.missed!!.total.avoidedLosses)
        assertEquals(1, report.undecided)
        assertNull(report(day.plusDays(1)))
    }

    @Test fun `a claim is tested only by later trades and waits for enough of them`() {
        val claim = Hypothesis(HypothesisType.TRADES_WIN, Kind.PAPER, from = start)
        positions += trade("held", opened = start - hour, closed = start + hour)
        repeat(4) { positions += trade("t$it", pnl = -5.0, r = -1.0) }
        val open = report(previous = claim)!!
        assertEquals(HypothesisState.OPEN, open.check!!.state)
        assertEquals(4, open.check!!.trades)
        assertEquals("the same claim goes on", claim, open.hypothesis)

        positions += trade("t4", pnl = 5.0, r = 1.0)
        val judged = report(previous = claim)!!
        assertEquals(HypothesisState.REFUTED, judged.check!!.state)
        assertEquals(-0.6, judged.check!!.avgR!!, 1e-9)
        assertEquals("a new claim starts after the day", start + 24 * hour, judged.hypothesis.from)
    }

    @Test fun `a claim nobody can answer ends after a week`() {
        val claim = Hypothesis(HypothesisType.SETUP_LOSES, Kind.PAPER, "rare", from = start - 6 * 24 * hour)
        positions += trade("other")
        assertEquals(HypothesisState.EXPIRED, report(previous = claim)!!.check!!.state)
        assertEquals(HypothesisState.OPEN, report(previous = claim.copy(from = claim.from + 24 * hour))!!.check!!.state)
    }

    @Test fun `declined ideas can answer a claim about them`() {
        val claim = Hypothesis(HypothesisType.DECLINED_WOULD_WIN, Kind.SHADOW, from = start, needed = 2)
        for (id in listOf("a", "b", "old")) proposals += idea(id, at = start - hour)
        positions += trade("a", Kind.SHADOW).copy(proposalId = "a")
        positions += trade("old", Kind.SHADOW, opened = start - hour, closed = start + hour).copy(proposalId = "old")
        assertEquals(1, report(previous = claim)!!.check!!.trades)
        positions += trade("b", Kind.SHADOW).copy(proposalId = "b")
        assertEquals(HypothesisState.SUPPORTED, report(previous = claim)!!.check!!.state)
    }

    @Test fun `a day without anything has no report and a scanned one has a testable claim`() {
        assertNull(report())
        journal +=
            JournalLine(
                ScanSummary.PREFIX + "1", start + hour, JournalEvent.SYSTEM, Kind.PAPER, "scanned=5 candidates=0",
                contextId = "A",
            )
        val quiet = report()!!
        assertTrue(quiet.sections.isEmpty())
        assertEquals(HypothesisType.TRADES_WIN, quiet.hypothesis.type)
        assertEquals(Kind.PAPER, quiet.hypothesis.kind)
        assertEquals(0, quiet.hypothesis.basisTrades)
    }

    @Test fun `a reset of the virtual portfolio neither hides the day's trades nor leaves old ones open`() {
        positions += trade("abandoned", closed = null, pnl = null).copy(portfolio = 0)
        positions += trade("mine", pnl = 10.0).copy(portfolio = start - hour)
        positions += trade("running", closed = null, pnl = null).copy(portfolio = start - hour)
        val before = report(resetAt = start - hour)!!.sections.single()
        assertEquals(10.0, before.net!!, 0.0)
        assertEquals(1, before.openAtEnd)
        val later = report(resetAt = start + 30 * hour)!!.sections.single()
        assertEquals("a reset on a later day changes nothing", before, later)
        val sameDay = report(resetAt = start + 5 * hour)!!.sections.single()
        assertEquals(10.0, sameDay.net!!, 0.0)
        assertEquals(0, sameDay.openAtEnd)
    }
}
