package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class StrategyRaceTest {
    private val hour = Timeframe.H1.millis
    private val day = 24 * hour
    private val start = 1_000 * day
    private val coins = listOf("ETHUSDT", "SOLUSDT")
    private val plan = StrategyPlan(Timeframe.H1, "close > 1", null, 2.0, 2.0, 24)

    private fun strategy(
        id: String,
        lineage: StrategyLineage? = null,
        status: StrategyStatus = StrategyStatus.TRIAL,
        days: Int = 400,
        maxBars: Int = 24,
    ): Strategy {
        val score = StrategyScore(60, 0.3, 0.5, 0.1, 5.0)
        return Strategy(
            id, "Ad $id", "Ne yapar", "Neden", plan.copy(maxBars = maxBars), coins, status, start,
            StrategyExam(0, 1, 2, score, score, 0.0, emptyList(), emptyList()), emptyList(),
            judged = coins.associateWith { start + days * day - hour }, lineage = lineage,
        )
    }

    private fun variant(
        trial: Int = 1,
        days: Int = 400,
        maxBars: Int = 24,
    ) = strategy("S2", StrategyLineage("S1", "S1", trial, "S1", start), days = days, maxBars = maxBars)

    private fun trade(
        id: String,
        dayNumber: Int,
        r: Double,
        symbol: String = "ETHUSDT",
        atHour: Int = 3,
        hours: Int = 5,
    ): StrategyTrade {
        val at = start + dayNumber * day + atHour * hour
        return StrategyTrade(id, symbol, Side.LONG, at, 100.0, 98.0, 104.0, r, at + hours * hour, 100.0, StrategyExit.TIME)
    }

    private fun daily(
        id: String,
        r: List<Double>,
    ) = r.flatMapIndexed { i, v -> listOf(trade(id, i, v), trade(id, i, v, "SOLUSDT")) }

    private fun race(
        mine: List<StrategyTrade>,
        theirs: List<StrategyTrade>,
        trial: Int = 1,
        days: Int = 400,
    ) = StrategyRace.of(variant(trial, days), strategy("S1", days = days), mine, theirs)

    /** Ahead on two days of three, behind on the third. */
    private fun better(count: Int) = List(count) { if (it % 3 == 2) -0.4 else 1.2 }

    private fun flat(count: Int) = List(count) { if (it % 2 == 0) 0.5 else -0.5 }

    @Test fun `the t tail matches the printed tables`() {
        assertEquals(0.025, StrategyRace.tail(2.145, 14), 1e-4)
        assertEquals(0.005, StrategyRace.tail(2.797, 24), 1e-4)
        assertEquals(0.05, StrategyRace.tail(6.314, 1), 1e-4)
        assertEquals(0.05, StrategyRace.tail(2.920, 2), 1e-4)
        assertEquals(0.5, StrategyRace.tail(0.0, 9), 1e-12)
    }

    @Test fun `each further variant of a family faces a stricter bar, and all of them share one error chance`() {
        val bars = (1..12).map { StrategyRace.critical(25, it) }
        assertTrue("$bars", bars.zipWithNext().all { (a, b) -> a < b })
        val spent = (1..10_000).sumOf { StrategyRace.alpha(it) * StrategyRace.LOOKS.size }
        assertTrue("$spent", spent < StrategyRace.FAMILY_ALPHA)
        assertEquals(StrategyRace.FAMILY_ALPHA / 2, StrategyRace.alpha(1) * StrategyRace.LOOKS.size, 1e-12)

        val mine = daily("S2", List(15) { if (it % 3 == 2) -0.3 else 1.0 })
        val theirs = daily("S1", List(15) { 0.0 })
        assertEquals(RaceVerdict.WON, race(mine, theirs, trial = 1).verdict)
        assertEquals("the same numbers do not do for the sixth try", RaceVerdict.RUNNING, race(mine, theirs, trial = 6).verdict)
    }

    @Test fun `no decision before fifteen independent blocks, and coins of one day are one`() {
        assertEquals(RaceVerdict.RUNNING, race(daily("S2", better(14)), daily("S1", flat(14))).verdict)
        val enough = race(daily("S2", better(16)), daily("S1", flat(16)))
        assertEquals("two coins a day, still one observation", 16, enough.evidence)
        assertEquals(32, enough.own.trades)
        assertEquals(1, enough.blockDays)
        assertEquals("the screen shows the stretch from the last decision point to the next", 15 to 25, enough.lastLook to enough.nextLook)
        assertEquals(0, race(daily("S2", better(14)), daily("S1", flat(14))).lastLook)
    }

    @Test fun `days on which both earned the same are no evidence`() {
        val same = List(50) { if (it % 2 == 0) 1.0 else -0.4 }
        val race = race(daily("S2", same), daily("S1", same))
        assertEquals(0, race.evidence)
        assertEquals(RaceVerdict.RUNNING, race.verdict)
        assertNull(race.needed)
    }

    @Test fun `a variant that is ahead by one lucky day does not win`() {
        val lucky = List(25) { if (it == 4) 30.0 else -0.1 }
        assertTrue(race(daily("S2", lucky), daily("S1", List(25) { 0.0 })).verdict != RaceVerdict.WON)
    }

    @Test fun `losing less than the incumbent is not enough to take its place`() {
        val race = race(daily("S2", List(30) { if (it % 3 == 0) -0.2 else -0.1 }), daily("S1", List(30) { -1.0 }))
        assertTrue(race.gain > 0)
        assertTrue(race.verdict != RaceVerdict.WON)
    }

    @Test fun `a variant that is behind at the second look is out`() {
        assertEquals(RaceVerdict.RUNNING, race(daily("S2", List(24) { -0.5 }), daily("S1", flat(24))).verdict)
        assertEquals(RaceVerdict.LOST, race(daily("S2", List(25) { -0.6 }), daily("S1", flat(25))).verdict)
    }

    @Test fun `trades from before the race and from blocks still open do not count`() {
        val mine = daily("S2", better(16))
        val theirs = daily("S1", flat(16))
        val old = List(40) { trade("S1", -50 + it, -5.0) }
        assertEquals(race(mine, theirs).gain, race(mine, theirs + old).gain, 1e-12)
        // Judged up to day 10: day 9 ended, but its trades could still be running until day 10 ends.
        val early = race(mine, theirs, days = 10)
        assertEquals(9, early.evidence)
        val late = trade("S2", 9, 9.0, atHour = 20, hours = 3)
        assertEquals(early.gain, race(mine + late, theirs, days = 10).gain, 1e-12)
    }

    @Test fun `what one side cannot show is left out on both`() {
        val mine = daily("S2", better(16))
        val theirs = daily("S1", flat(16))
        val lost = theirs.map { if (it.symbol == "SOLUSDT" && it.entryAt < start + 2 * day) it.copy(reason = StrategyExit.UNKNOWN) else it }
        assertEquals(30, race(mine, lost).own.trades)
        assertEquals(30, race(mine, lost).other.trades)
        // The incumbent held SOL into the third day, so it could not take what the variant took there.
        val held = trade("S1", -3, 2.0, "SOLUSDT", hours = 5 * 24 + 10)
        assertEquals(29, race(mine, theirs + held).own.trades)
        val open = trade("S1", -3, 2.0, "SOLUSDT").copy(exitAt = null, exit = null, reason = null)
        assertEquals(16, race(mine, theirs + open).own.trades)
    }

    @Test fun `a coin that stopped trading does not hold the race up`() {
        val stuck = mapOf("ETHUSDT" to start + 100 * day, "SOLUSDT" to start + 3 * day - hour)
        val race = StrategyRace.of(variant().copy(judged = stuck), strategy("S1"), daily("S2", better(16)), daily("S1", flat(16)))
        assertEquals(16, race.evidence)
        assertEquals("SOL counts only while both judged it", 16 + 2, race.own.trades)
        val behind = stuck + ("SOLUSDT" to start + 96 * day)
        assertEquals(16, StrategyRace.of(variant().copy(judged = behind), strategy("S1"), daily("S2", better(16)), daily("S1", flat(16))).evidence)
    }

    @Test fun `long trades make long blocks`() {
        val slow = variant(maxBars = 100)
        val race = StrategyRace.of(slow, strategy("S1"), daily("S2", better(40)), daily("S1", flat(40)))
        assertEquals(5, race.blockDays)
        assertEquals(8, race.evidence)
        assertEquals(80, StrategyRace.fewestDays(slow.plan, plan))
    }

    @Test fun `a verdict stays what it was when more days follow`() {
        val mine = daily("S2", better(15) + List(5) { 0.5 })
        assertEquals(RaceVerdict.WON, race(mine, daily("S1", List(20) { 0.0 })).verdict)
        assertEquals(RaceVerdict.WON, race(mine.take(30), daily("S1", List(15) { 0.0 })).verdict)
    }

    @Test fun `a phone that slept past a decision reaches the verdict an awake one took there`() {
        // Clearly ahead in the first fifteen blocks, far behind afterwards: awake, the race ended at fifteen.
        val mine = daily("S2", better(15) + List(20) { -5.0 })
        val theirs = daily("S1", List(35) { 0.0 })
        assertEquals(RaceVerdict.WON, race(mine.take(30), theirs.take(30)).verdict)
        assertEquals(RaceVerdict.WON, race(mine, theirs).verdict)
    }

    @Test fun `equals rarely replace an incumbent, however the results are spread`() {
        val random = Random(7)
        val spreads: List<() -> Double> =
            listOf(
                { random.nextGaussian() },
                { if (random.nextDouble() < 0.4) 1.45 else -1.05 },
                { if (random.nextDouble() < 0.72) 0.4 else -1.05 },
            )
        for ((i, spread) in spreads.withIndex()) {
            var wrong = 0
            repeat(1_500) {
                // A sum of two sides with the same law: neither is better.
                val mine = List(95) { d -> trade("S2", d, spread() + 0.3) }
                val theirs = List(95) { d -> trade("S1", d, spread() + 0.3) }
                if (race(mine, theirs).verdict == RaceVerdict.WON) wrong++
            }
            assertTrue("spread $i: $wrong of 1500", wrong <= 1_500 * StrategyRace.FAMILY_ALPHA / 2)
        }
    }

    @Test fun `a proven incumbent leaves only for a variant with a proof of its own`() {
        val mine = daily("S2", better(16))
        val theirs = daily("S1", List(16) { 0.0 })
        val now = start + 40 * day

        fun next(
            incumbent: StrategyStatus,
            exams: Int,
        ) = StrategyRace.next(variant(), strategy("S1", status = incumbent), mine, theirs, exams, now)?.kind
        assertEquals(StrategyStepKind.TOOK_OVER, next(StrategyStatus.TRIAL, 1_000_000))
        assertEquals(StrategyStepKind.TOOK_OVER, next(StrategyStatus.PROVEN, 1))
        assertNull("it won the race but its own profit could still be luck", next(StrategyStatus.PROVEN, 1_000_000))
    }

    @Test fun `a racing variant is never proven, and a race ends in time`() {
        val mine = daily("S2", better(30))
        assertEquals(StrategyStepKind.PROVEN, StrategyJudge.next(variant(), mine, 1, start + 40 * day)?.kind)
        assertNull(StrategyRace.next(variant(), strategy("S1"), mine, mine.map { it.copy(strategyId = "S1") }, 1, start + 200 * day))
        val over = StrategyRace.next(variant(), strategy("S1"), mine, mine.map { it.copy(strategyId = "S1") }, 1, start + 241 * day)
        assertEquals(StrategyStepKind.OUTRACED, over?.kind)
    }

    @Test fun `a variant that loses by itself is retired like any trial`() {
        val mine = daily("S2", List(12) { if (it % 2 == 0) 0.5 else -0.6 })
        assertEquals(StrategyStepKind.RETIRED_LOSS, StrategyRace.next(variant(), strategy("S1"), mine, emptyList(), 1, start + 30 * day)?.kind)
    }

    @Test fun `a variant's proof rests on its own live trades, not on the history its parent was chosen from`() {
        val live = daily("S2", better(6))
        assertEquals(StrategyScore.of(live), StrategyJudge.evidence(variant(), live))
        assertTrue(StrategyJudge.evidence(strategy("S1"), live).trades > live.size)
        assertEquals(1, StrategyJudge.examsAround(strategy("S1"), listOf(strategy("S1"))))
        assertEquals("every try of the family raises the bar", 8, StrategyJudge.examsAround(variant(trial = 7), listOf(variant(trial = 7))))
    }

    @Test fun `what changed is named`() {
        assertEquals(setOf(StrategyChange.ENTRY), plan.copy(long = "close > 2").changesFrom(plan))
        assertEquals(setOf(StrategyChange.EXIT), plan.copy(targetR = 3.0).changesFrom(plan))
        assertEquals(setOf(StrategyChange.REGIME), plan.copy(regimes = listOf(MarketRegime.UP)).changesFrom(plan))
        assertEquals(emptySet<StrategyChange>(), plan.copy(waitMinutes = 99).changesFrom(plan))
    }
}
