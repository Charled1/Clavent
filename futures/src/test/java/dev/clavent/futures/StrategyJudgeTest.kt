package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyJudgeTest {
    private val day = 24 * 60 * 60_000L
    private val created = 1_000 * day

    private fun score(
        trades: Int,
        avgR: Double,
        error: Double?,
        drop: Double = 3.0,
    ) = StrategyScore(trades, avgR, 0.5, error, drop)

    private fun strategy(
        sealed: StrategyScore = score(40, 0.3, 0.15),
        status: StrategyStatus = StrategyStatus.TRIAL,
        id: String = "S1",
        at: Long = created,
    ) = Strategy(
        id, "Ad", "Ne yapar", "Neden", StrategyPlan(Timeframe.H1, "close > 1", null, 2.0, 2.0, 24), listOf("ETHUSDT"), status, at,
        StrategyExam(0, 1, 2, score(90, 0.3, 0.1), sealed, 0.0, emptyList(), emptyList()), emptyList(),
    )

    private fun trades(vararg r: Double) =
        r.mapIndexed { i, v ->
            val at = created + i * day
            StrategyTrade("S1", "ETHUSDT", Side.LONG, at, 100.0, 98.0, 104.0, v, at + 1, 100.0, StrategyExit.TIME)
        }

    @Test fun oneGoodDayCannotPromoteAnOtherwiseLosingTrial() {
        val rows =
            trades(*DoubleArray(20) { if (it < 10) 1.0 else -0.1 })
                .mapIndexed { i, row -> if (i < 10) row.copy(entryAt = created, exitAt = created + 1) else row }
        val candidate = strategy(sealed = score(100, 2.0, 0.1))
        assertTrue(StrategyJudge.evidence(candidate.exam, rows).z > StrategyJudge.bar(1))
        assertNull(next(candidate, rows))
    }

    private fun wins(
        count: Int,
        gain: Double = 1.0,
    ) = trades(*DoubleArray(count) { if (it % 3 == 2) -1.0 else gain })

    private fun next(
        s: Strategy,
        t: List<StrategyTrade>,
        exams: Int = 1,
        now: Long = created + 60 * day,
    ) = StrategyJudge.next(s, t, exams, now)?.kind

    @Test fun `nineteen good trades are not a proof, twenty can be`() {
        assertNull(next(strategy(), wins(19)))
        assertEquals(StrategyStepKind.PROVEN, next(strategy(), wins(21)))
    }

    @Test fun `the more exams were taken, the more a strategy must show`() {
        assertEquals(1.96, StrategyJudge.bar(1), 1e-9)
        assertEquals(2.71, StrategyJudge.bar(8), 1e-9)
        val thin = wins(21, gain = 0.8)
        val z = StrategyJudge.evidence(strategy().exam, thin).z
        assertTrue("the case sits between the two bars: $z", z > StrategyJudge.bar(1) && z < StrategyJudge.bar(64))
        assertEquals(StrategyStepKind.PROVEN, next(strategy(), thin, exams = 1))
        assertNull(next(strategy(), thin, exams = 64))
    }

    @Test fun `exams of the month before count, later and older ones do not`() {
        val mine = strategy()
        val all = listOf(mine, strategy(id = "S2", at = created - 5 * day), strategy(id = "S3", at = created - 40 * day), strategy(id = "S4", at = created + day))
        assertEquals(2, StrategyJudge.examsAround(mine, all))
    }

    @Test fun `twenty trades without a gain end it`() {
        assertEquals(StrategyStepKind.RETIRED_LOSS, next(strategy(), trades(*DoubleArray(20) { if (it % 2 == 0) 0.9 else -1.0 })))
        assertNull(next(strategy(), trades(*DoubleArray(19) { if (it % 2 == 0) 0.9 else -1.0 })))
    }

    @Test fun `a fall far beyond anything in its tests ends it at once`() {
        assertEquals(8.0, StrategyJudge.dropLimit(strategy().exam), 1e-9)
        assertNull(next(strategy(), trades(*DoubleArray(7) { -1.0 })))
        assertEquals(StrategyStepKind.RETIRED_DRAWDOWN, next(strategy(), trades(*DoubleArray(8) { -1.0 })))
        val rough = strategy(sealed = score(40, 0.3, 0.15, drop = 8.0))
        assertNull("its own tests already fell 8R", next(rough, trades(*DoubleArray(11) { -1.0 })))
        assertEquals(StrategyStepKind.RETIRED_DRAWDOWN, next(rough, trades(*DoubleArray(12) { -1.0 })))
    }

    @Test fun `a proven strategy goes back on trial when newer trades stop carrying it`() {
        val proven = strategy(status = StrategyStatus.PROVEN)
        assertNull(next(proven, wins(30)))
        val faded = wins(30).map { it.r } + List(40) { if (it % 2 == 0) 1.05 else -1.0 }
        assertEquals(StrategyStepKind.WEAKENED, next(proven, trades(*faded.toDoubleArray())))
        assertEquals(StrategyStatus.TRIAL, StrategyJudge.statusAfter(StrategyStepKind.WEAKENED))
    }

    @Test fun `old success does not protect it for ever`() {
        val rows = List(200) { if (it % 3 == 2) -1.0 else 1.0 } + List(60) { if (it % 2 == 0) 0.9 else -1.0 }
        assertEquals(StrategyStepKind.RETIRED_LOSS, next(strategy(status = StrategyStatus.PROVEN), trades(*rows.toDoubleArray())))
    }

    @Test fun `four months without a verdict end a trial, not a proven one`() {
        assertEquals(StrategyStepKind.RETIRED_UNDECIDED, next(strategy(), wins(6), now = created + 121 * day))
        assertNull(next(strategy(status = StrategyStatus.PROVEN), wins(30), now = created + 121 * day))
        assertNull(next(strategy(status = StrategyStatus.RETIRED), wins(30)))
    }
}
