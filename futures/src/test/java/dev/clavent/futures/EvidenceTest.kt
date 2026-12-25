package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EvidenceTest {
    private val day = 24 * 3_600_000L

    private fun trade(
        n: Int,
        r: Double,
        kind: Kind = Kind.PAPER,
        value: Double? = null,
        plan: PositionPlan? = null,
        perDay: Int = 4,
    ) = Position(
        "$kind-$value-$n-${plan != null}", kind, null, "LINKUSDT", Side.LONG, 100.0, 1.0, 99.0, 102.0, n * day / perDay, 0L,
        experiment = value?.let { Experiment(RuleKey.R8B, it) },
        closedAt = n * day / perDay + 3_600_000L, pnl = r, r = r, contextId = "ctx", setup = "trend", management = plan,
    )

    private fun rows(
        random: Random,
        win: Double,
        kind: Kind = Kind.PAPER,
        value: Double? = null,
        n: Int = 120,
    ) = List(n) { trade(it, if (random.nextDouble() < win) 1.85 else -1.15, kind, value) }

    @Test fun `six tries at one threshold share one chance of luck`() {
        val random = Random(7)
        val runs = 500
        val wrong =
            (1..runs).count {
                val normal = rows(random, 1.15 / 3)
                val tried = (1..6).flatMap { rows(random, 1.15 / 3, Kind.EXPERIMENT, 2.0 + it / 10.0) }
                listOf(30, 60, 120).any { n ->
                    val seen = (normal.take(n) + tried.groupBy { it.experiment }.values.flatMap { it.take(n) })
                    Trials.of(seen) { 0L }.any { it.verdict is Verdict.Better }
                }
            }
        assertTrue("false accept $wrong of $runs", wrong < runs * 0.05)
    }

    @Test fun `a trial that is really better is found`() {
        val random = Random(11)
        val found =
            (1..200).count {
                // 0.8 times the risk better on average.
                val better = rows(random, 1.95 / 3, Kind.EXPERIMENT, 2.0)
                Stats.experimentVerdict(better, rows(random, 1.15 / 3)) is Verdict.Better
            }
        assertTrue("found $found of 200", found > 180)
    }

    @Test fun `a kind of trade that earns is almost never banned, one that loses is`() {
        val random = Random(3)

        fun banned(win: Double) = (1..1_000).count { Evidence.of(rows(random, win))?.let { it.high < 0 } == true }
        val earning = banned(1.30 / 3)
        assertTrue("an earning kind was banned $earning of 1000 times", earning < 20)
        val losing = banned(0.55 / 3)
        assertTrue("a losing kind was banned $losing of 1000 times", losing > 900)
    }

    @Test fun `only full looks count, and what a look saw stays`() {
        val losing = List(29) { trade(it, -1.0) }
        assertNull(Evidence.of(losing))
        val clear = Evidence.of(losing + trade(29, -1.0))!!
        assertEquals(30, clear.trades)
        val later = losing + trade(29, -1.0) + List(29) { trade(30 + it, 1.0) }
        assertEquals("trades between two looks change nothing", clear, Evidence.of(later))
        assertEquals(60, Evidence.nextLook(30))
        assertNull(Evidence.nextLook(120))
    }

    @Test fun `forty trades of two days are two days`() {
        assertNull(Evidence.of(List(40) { trade(it, -1.0, perDay = 20) }))
        assertNotNull(Evidence.of(List(40) { trade(it, -1.0) }))
    }

    @Test fun `a trial is compared only with trades that leave the same way`() {
        val plan = PositionPlan(0.4, 0.7, 0.4, 1.5, 4, 1440)
        val fixed = List(30) { trade(it, 1.8, Kind.EXPERIMENT, 2.0) }
        val managed = List(30) { trade(it, 0.2, plan = plan) }
        assertEquals(Verdict.NotEnough(0, baseline = true), Trials.of(fixed + managed) { 0L }.single().verdict)
        val alike = List(30) { trade(it, 0.2) }
        assertTrue(Trials.of(fixed + managed + alike) { 0L }.single().verdict is Verdict.Better)
    }

    @Test fun `risk per trade is no trial`() {
        val rows = List(30) { trade(it, 2.0, Kind.EXPERIMENT, 2.0).copy(experiment = Experiment(RuleKey.R6, 1.0)) } + List(30) { trade(it, 0.1) }
        assertTrue(Trials.of(rows) { 0L }.isEmpty())
    }

    @Test fun `the normal value`() {
        assertEquals(1.960, Evidence.quantile(0.975), 0.001)
        assertEquals(-2.326, Evidence.quantile(0.01), 0.001)
        assertEquals(0.0, Evidence.quantile(0.5), 0.0)
    }
}
