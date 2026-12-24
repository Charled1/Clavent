package dev.clavent.ui.futures

import dev.clavent.futures.StrategyCode
import dev.clavent.futures.StrategyExit
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyStepKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyBoardTest {
    private val day = 24 * 60 * 60_000L
    private val now = StrategySamples.NOW
    private val board = StrategySamples.board

    @Test fun `running strategies come proven first, and every exam counts`() {
        assertEquals(listOf("S4", "S5"), board.active.map { it.strategy.id })
        assertEquals(setOf("S1", "S2", "S3"), board.ended.map { it.strategy.id }.toSet())
        assertEquals(listOf(5, 3, 1), listOf(board.exams, board.passed, board.proven))
        assertTrue(StrategySamples.none.empty)
        StrategySamples.strategies.forEach { StrategyCode.of(it.plan) }
        assertEquals(board.active.first(), board.line("S4"))
        assertNull(board.line("S99"))
        assertNull(board.line(null))
    }

    @Test fun `a variant stands after the strategy it races, with the race over their shared window`() {
        val race = StrategySamples.raceBoard
        assertEquals(listOf("S4", "S7", "S6", "S5"), race.active.map { it.strategy.id })
        val line = race.line("S6")!!
        assertEquals("S4", line.race!!.rival.id)
        assertEquals("S4", line.parent!!.id)
        assertEquals(2, line.race.race.blockDays)
        val shared = line.race.race.other
        assertTrue("older trades of the incumbent stay out", shared.trades in 1 until race.line("S4")!!.live.trades)
        assertEquals("a variant is judged on its live trades alone", line.live.trades, line.evidence.trades)
        assertEquals(0, race.line("S7")!!.race!!.race.evidence)
        assertNull(race.line("S4")!!.race)
        assertTrue(board.active.none { it.race != null || it.parent != null })
    }

    @Test fun `the month counts what closed in it, also of a strategy that was dropped since`() {
        val night = StrategySamples.night
        val closed = StrategySamples.trades.first { it.strategyId == "S4" && it.reason == StrategyExit.TARGET }
        val trades =
            listOf(
                closed.copy(strategyId = "S2", entryAt = now - 3 * day, exitAt = now - 2 * day, r = -1.0),
                closed.copy(entryAt = now - 5 * day, exitAt = now - 4 * day, r = 3.0),
                closed.copy(entryAt = now - 40 * day, exitAt = now - 31 * day, r = 50.0),
                closed.copy(entryAt = now - 6 * day, exitAt = now - 5 * day, r = 0.0, reason = StrategyExit.UNKNOWN),
                closed.copy(entryAt = now - day, exitAt = null, exit = null, reason = null, r = 9.0),
            )
        val month = StrategyBoard.of(listOf(night, night.copy(id = "S2", status = StrategyStatus.RETIRED)), trades, now)
        assertEquals(2, month.month.trades)
        assertEquals(2.0, month.month.totalR, 1e-9)
        assertEquals(0.0, month.monthCurve.first(), 0.0)
        assertEquals("the curve ends at the total above it", 2.0, month.monthCurve.last(), 1e-9)
        assertEquals(3.0, month.monthCurve.max(), 1e-9)
    }

    @Test fun `a trial shows how many trades its verdict still needs`() {
        val trial = board.line("S5")!!
        assertEquals(StrategyJudge.MIN_LIVE - 8, trial.left)
        assertEquals(0, board.line("S4")!!.left)
        assertEquals(listOf("ETHUSDT"), board.line("S4")!!.open.map { it.symbol })
    }

    @Test fun `the mark on the gauge is where the status changes`() {
        val proven = board.line("S4")!!
        val exams = StrategyJudge.examsAround(proven.strategy, StrategySamples.strategies)
        val toWin = StrategyJudge.needed(proven.strategy.copy(status = StrategyStatus.TRIAL), proven.evidence, exams)!!
        assertEquals(StrategyJudge.bar(exams) * proven.evidence.error!!, toWin, 1e-12)
        assertTrue("a proof is not lost at the line where it was won", proven.needed!! < toWin)
        assertTrue(proven.evidence.avgR > proven.needed)
    }

    @Test fun `the notebook is newest first and only real news make a notice`() {
        assertEquals(board.diary.map { it.step.at }.sortedDescending(), board.diary.map { it.step.at })
        assertEquals(7, board.diary.size)
        assertTrue(StrategyStepKind.PASSED.worthANotice() && StrategyStepKind.PROVEN.worthANotice() && StrategyStepKind.RETIRED_LOSS.worthANotice())
        assertFalse(StrategyStepKind.FAILED_LOSS.worthANotice())
        assertTrue(StrategyStepKind.TOOK_OVER.worthANotice())
        assertFalse("the winner's notice tells it", StrategyStepKind.REPLACED.worthANotice() || StrategyStepKind.OUTRACED.worthANotice())
        assertFalse("the user ended it themselves", StrategyStepKind.RETIRED_BY_USER.worthANotice())
    }

    @Test fun `a young live part stays visible next to a long practice`() {
        assertEquals(1f, partEnds(listOf(5)).single(), 1e-6f)
        val ends = partEnds(listOf(125, 42, 1))
        assertEquals(1f, ends.last(), 1e-6f)
        assertTrue("${1 - ends[1]}", 1 - ends[1] > 0.15f)
        assertTrue(ends.zipWithNext().all { (a, b) -> a < b })
    }
}
