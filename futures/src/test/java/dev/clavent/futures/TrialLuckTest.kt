package dev.clavent.futures

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * ADR-0103: how often luck passes for a better rule. Both sides follow the very same rule: a full win makes 1.85 times
 * the risk, a full loss costs 1.15 times, and the edge is zero. The verdict is asked after every single trade.
 */
class TrialLuckTest {
    private val day = 24 * 3_600_000L

    private fun trade(
        n: Int,
        kind: Kind,
        r: Double,
    ) = Position(
        "$kind-$n", kind, null, "LINKUSDT", Side.LONG, 100.0, 1.0, 99.0, 102.0, n * day / 4, 0L,
        experiment = if (kind == Kind.EXPERIMENT) Experiment(RuleKey.R8B, 2.0) else null,
        closedAt = n * day / 4 + 3_600_000L, pnl = r, r = r, contextId = "ctx",
    )

    private fun rows(
        kind: Kind,
        random: Random,
        win: Double,
    ) = List(120) { trade(it, kind, if (random.nextDouble() < win) 1.85 else -1.15) }

    private val fair = 1.15 / 3.0

    @Test fun `two identical rules are called different in under one of twenty cases`() {
        val random = Random(20261223)
        val runs = 1_000
        val wrong =
            (1..runs).count {
                val a = rows(Kind.EXPERIMENT, random, fair)
                val b = rows(Kind.PAPER, random, fair)
                (30..120).any { n -> Stats.experimentVerdict(a.take(n), b.take(n)) is Verdict.Better }
            }
        val share = wrong.toDouble() / runs
        println("false accept: $wrong of $runs")
        assertTrue("false accept $share", share < 0.05)
    }
}
