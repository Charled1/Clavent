package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateScorecardTest {
    private val now = 1_700_000_000_000L
    private val day = 24 * 60 * 60_000L

    private fun lesson(
        id: String,
        kind: Kind = Kind.PAPER,
        verdicts: List<GateVerdict> = emptyList(),
        tags: List<String> = emptyList(),
    ) = Lesson(id, "trade-$id", kind, "BTCUSDT", "trend", "x", "y", tags, now, "m", gateVerdicts = verdicts)

    private fun judged(
        id: String,
        rule: String,
        action: GateAction,
        kind: GateVerdictKind,
        tradeKind: Kind = Kind.PAPER,
    ) = lesson(id, kind = tradeKind, verdicts = listOf(GateVerdict(rule, action, kind)))

    @Test fun `no verdicts means no rows`() {
        assertTrue(GateScorecard.score(emptyList(), Kind.PAPER).isEmpty())
        assertTrue(GateScorecard.score(listOf(lesson("a")), Kind.PAPER).isEmpty())
    }

    @Test fun `four wrong blocks are still need-data while five are a demotion`() {
        val four = (0 until 4).map { judged("w$it", "L3", GateAction.BLOCK, GateVerdictKind.WRONG) }
        assertEquals(GateScoreVerdict.NEED_DATA, GateScorecard.score(four, Kind.PAPER).single().verdict)
        val five = four + judged("w4", "L3", GateAction.BLOCK, GateVerdictKind.WRONG)
        val row = GateScorecard.score(five, Kind.PAPER).single()
        assertEquals(5, row.blockTotal)
        assertEquals(5, row.wrongAsBlock)
        assertEquals(GateScoreVerdict.DEMOTE_SUGGESTED, row.verdict)
    }

    @Test fun `mostly wrong blocks demote and mostly right blocks stay good`() {
        val mixed =
            listOf(
                judged("a", "L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                judged("b", "L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                judged("c", "L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                judged("d", "L3", GateAction.BLOCK, GateVerdictKind.RIGHT),
                judged("e", "L3", GateAction.BLOCK, GateVerdictKind.PARTIAL),
            )
        assertEquals(GateScoreVerdict.DEMOTE_SUGGESTED, GateScorecard.score(mixed, Kind.PAPER).single().verdict)
        val good =
            listOf(
                judged("a", "L3", GateAction.BLOCK, GateVerdictKind.RIGHT),
                judged("b", "L3", GateAction.BLOCK, GateVerdictKind.RIGHT),
                judged("c", "L3", GateAction.BLOCK, GateVerdictKind.RIGHT),
                judged("d", "L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                judged("e", "L3", GateAction.BLOCK, GateVerdictKind.WRONG),
            )
        assertEquals(GateScoreVerdict.GOOD, GateScorecard.score(good, Kind.PAPER).single().verdict)
    }

    @Test fun `kinds stay separate and tag-only lessons still count`() {
        val lessons =
            listOf(
                lesson("p", tags = listOf("gate-L3", "L3-wrong-as-block")),
                judged("r", "L3", GateAction.WARN, GateVerdictKind.RIGHT, Kind.REAL),
            )
        val paper = GateScorecard.score(lessons, Kind.PAPER).single()
        assertEquals(1, paper.wrongAsBlock)
        val real = GateScorecard.score(lessons, Kind.REAL).single()
        assertEquals(1, real.rightAsWarn)
        assertEquals(2, GateScorecard.score(lessons).size)
    }

    @Test fun `warn-only evidence cannot call a block good`() {
        val lessons = (0 until 6).map { judged("w$it", "L5", GateAction.WARN, GateVerdictKind.RIGHT) }
        val row = GateScorecard.score(lessons, Kind.PAPER).single()
        assertEquals(0, row.blockTotal)
        assertEquals(6, row.rightAsWarn)
        assertEquals(GateScoreVerdict.NEED_DATA, row.verdict)
    }

    private fun position(
        id: String,
        kind: Kind,
        setup: String?,
        r: Double,
        pnl: Double,
    ) = Position(
        id = id,
        kind = kind,
        proposalId = null,
        symbol = "BTCUSDT",
        side = Side.LONG,
        entry = 100.0,
        qty = 1.0,
        stop = 95.0,
        tp = 110.0,
        openedAt = now - day,
        lastCandleTime = now,
        closedAt = now,
        exit = 110.0,
        exitReason = ExitReason.TP,
        pnl = pnl,
        r = r,
        setup = setup,
    )

    @Test fun `setup scorecard reports n win rate average R expectancy and the low-sample flag`() {
        val trades =
            listOf(
                position("a", Kind.PAPER, "trend", 2.0, 20.0),
                position("b", Kind.PAPER, "trend", -1.0, -10.0),
                position("c", Kind.PAPER, "trend", 3.0, 30.0),
                position("d", Kind.PAPER, "trend", -1.0, -10.0),
            )
        val row = SetupScorecard.score(trades, Kind.PAPER).single()
        assertEquals("trend", row.setup)
        assertEquals(4, row.trades)
        assertEquals(0.5, row.winRate, 1e-9)
        assertEquals(0.75, row.avgR, 1e-9)
        assertEquals(7.5, row.expectancy, 1e-9)
        assertTrue(row.lowSample)
        val ten = trades + (0 until 6).map { position("x$it", Kind.PAPER, "trend", 1.0, 10.0) }
        assertFalse(SetupScorecard.score(ten, Kind.PAPER).single().lowSample)
    }

    @Test fun `setup scorecard ignores other kinds open trades and blank setups`() {
        val trades =
            listOf(
                position("real", Kind.REAL, "trend", 2.0, 20.0),
                position("open", Kind.PAPER, "trend", 2.0, 20.0).copy(closedAt = null, pnl = null, r = null),
                position("blank", Kind.PAPER, " ", 2.0, 20.0),
                position("ok", Kind.PAPER, "pullback", 1.0, 10.0),
            )
        assertEquals(listOf("pullback"), SetupScorecard.score(trades, Kind.PAPER).map { it.setup })
    }
}
