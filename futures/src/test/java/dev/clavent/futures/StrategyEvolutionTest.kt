package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Variants from the exam to the incumbent's place, on a made-up market whose behaviour is known (ADR-0094). */
class StrategyEvolutionTest {
    private val hour = Timeframe.H1.millis
    private val day = 24 * hour
    private val coins = listOf("ETHUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT")
    private val store = InMemoryFuturesStore()
    private val market = HashMap<String, List<Candle>>()
    private var now = TOTAL * hour + 60_000
    private val steps = mutableListOf<Pair<String, StrategyStepKind>>()
    private val signals = mutableListOf<StrategyTrade>()
    private val history = history()
    private val lab = StrategyLab(store, history, { 0.001 }, { now }, { s, step -> steps += s.id to step.kind })
    private val runner = StrategyRunner(store, lab, history, { 0.001 }, { now }, { _, trade -> signals += trade })

    private fun history() =
        CandleHistory({ symbol, _, limit, end -> market.getValue(symbol).filter { it.openTime <= minOf(end ?: Long.MAX_VALUE, now) }.takeLast(limit) }, { now })

    /** After a 3.5 % drop the price climbs for [climb] candles, so a rule that leaves after a few gives most of it away. */
    private fun market(climb: Int = 12) =
        coins.forEachIndexed { i, coin ->
            val random = Random(100 + i)
            var price = 100.0
            var rising = 0
            market[coin] =
                List(TOTAL.toInt() + 4_000) {
                    val open = price
                    val dip = rising == 0 && random.nextDouble() < 0.03
                    price *= 1 + (if (rising > 0) 0.005 else 0.0) + (random.nextDouble() - 0.5) * 0.008 - if (dip) 0.035 else 0.0
                    if (rising == 0 && !dip) price *= 1 - 0.0005
                    rising = if (dip) climb else (rising - 1).coerceAtLeast(0)
                    Candle(it * hour, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 1.0)
                }
        }

    private val short = StrategyPlan(Timeframe.H1, long = "change(2) < -2.5", stopAtr = 2.0, targetR = 3.0, maxBars = 3)
    private val patient = short.copy(maxBars = 12)

    private fun draft(
        plan: StrategyPlan = short,
        parentId: String? = null,
        name: String = "Dipten dönüş",
    ) = StrategyDraft(name, "Sert düşüşten sonra alır.", "Panik satışı geri döner.", plan, if (parentId == null) coins else emptyList(), parentId)

    private fun refusal(block: () -> Unit) = assertThrows(StrategyRuleException::class.java) { block() }.message.orEmpty()

    private fun strategy(id: String) = store.strategies().first { it.id == id }

    private fun live(
        hours: Int,
        until: () -> Boolean = { false },
    ) {
        repeat(hours) {
            if (until()) return
            now += hour
            runBlocking { runner.tick() }
        }
    }

    @Test fun `a variant is compared with its parent on the practice period of both`() {
        market()
        lab.submit(draft())
        val practice = lab.practice(patient, emptyList(), "S1")
        val versus = practice.versus!!
        assertEquals("S1", versus.parentId)
        assertEquals(setOf(StrategyChange.EXIT), versus.changes)
        assertEquals(coins, practice.symbols)
        assertTrue(versus.own.totalR > versus.parent.totalR)
        assertNull(practice.notReady, practice.notReady)
        assertNull(lab.practice(patient, coins).versus)
        lab.retire("S1", StrategyStepKind.RETIRED_BY_USER)
        lab.submit(draft(patient, name = "Sabırlı"))
        assertEquals("its parent S2 earned as much on the same practice period", lab.practice(short, emptyList(), "S2").notReady)
    }

    @Test fun `the comparison with the parent never reads the sealed part`() {
        market()
        lab.submit(draft())
        // The long average warms up later, so the two sealed parts do not begin at the same candle.
        val slow = patient.copy(long = "change(2) < -2.5 and close > 0.5 * sma(100)")
        val before = lab.practice(slow, emptyList(), "S1")
        val alone = lab.practice(short, coins)
        assertTrue(before.sealedFrom != alone.sealedFrom)
        val seal = minOf(before.sealedFrom, alone.sealedFrom) / hour
        market.replaceAll { _, rows -> rows.map { if (it.openTime / hour < seal) it else it.copy(open = 1.0, high = 1.1, low = 0.9, close = 1.0) } }
        val other = StrategyLab(store, history(), { 0.001 }, { now })
        val after = other.practice(slow, emptyList(), "S1")
        assertEquals(before.versus!!.own, after.versus!!.own)
        assertEquals(before.versus!!.parent, after.versus!!.parent)
    }

    @Test fun `a better variant takes its incumbent's place on live prices only`() {
        market()
        lab.submit(draft())
        val variant = lab.submit(draft(patient, "S1", "Sabırlı dönüş"))
        assertEquals(StrategyLineage("S1", "S1", 1, "S1", now), variant.lineage)
        assertTrue(variant.racing)
        assertEquals(coins, variant.symbols)
        val began = now
        live(2_000) { strategy("S1").status == StrategyStatus.RETIRED }

        val parent = strategy("S1")
        val winner = strategy("S2")
        assertEquals(StrategyStepKind.REPLACED, parent.steps.last().kind)
        assertEquals("Sabırlı dönüş", parent.steps.last().note)
        assertTrue(steps.toString(), "S2" to StrategyStepKind.TOOK_OVER in steps)
        assertFalse(winner.racing)
        assertTrue(winner.active)
        assertTrue("fifteen blocks need at least sixteen days", now - began >= 16 * day)
        assertTrue("it was never proven while it raced", steps.indexOf("S2" to StrategyStepKind.PROVEN).let { it < 0 || it > steps.indexOf("S2" to StrategyStepKind.TOOK_OVER) })
        assertTrue("one seat in the family", store.strategies().count { it.active && it.family == "S1" && !it.racing } == 1)
        assertTrue(store.strategyTrades("S1").none { it.open })
    }

    @Test fun `a proven incumbent keeps its signals until a proven variant follows it at once`() {
        market()
        lab.submit(draft())
        live(1_500) { strategy("S1").status == StrategyStatus.PROVEN }
        assertEquals(StrategyStatus.PROVEN, strategy("S1").status)
        signals.clear()
        lab.submit(draft(patient, "S1", "Sabırlı dönüş"))
        live(2_300) { strategy("S1").status == StrategyStatus.RETIRED }
        assertEquals(StrategyStatus.RETIRED, strategy("S1").status)
        assertEquals(StrategyStatus.PROVEN, strategy("S2").status)
        assertEquals(listOf("S2" to StrategyStepKind.TOOK_OVER, "S2" to StrategyStepKind.PROVEN), steps.takeLast(2))
        val taken = strategy("S2").steps.last().at
        assertTrue(signals.isNotEmpty())
        assertTrue("a racing variant sends no signal", signals.filter { it.strategyId == "S2" }.all { it.entryAt >= taken - hour })
        assertEquals("one signal per coin and candle", signals.size, signals.distinctBy { it.symbol to it.entryAt }.size)
    }

    @Test fun `a phone that slept reaches the same verdict`() {
        market()
        lab.submit(draft())
        lab.submit(draft(patient, "S1"))
        val begun = store.strategies()
        live(900)
        val other = InMemoryFuturesStore().apply { begun.forEach { saveStrategy(it) } }
        val otherLab = StrategyLab(other, history, { 0.001 }, { now })
        val sleeper = StrategyRunner(other, otherLab, history, { 0.001 }, { now })
        // The variant looks first, so the incumbent's candles arrive with the second look.
        runBlocking { sleeper.tick() }
        now += hour
        runBlocking { sleeper.tick() }
        val awake = store.strategies().associate { it.id to (it.status == StrategyStatus.RETIRED) }
        assertEquals(awake, other.strategies().associate { it.id to (it.status == StrategyStatus.RETIRED) })
        assertTrue("the case decides something", awake.getValue("S1"))
    }

    @Test fun `what cannot race is refused without an exam`() {
        market()
        lab.submit(draft())
        assertTrue(refusal { lab.submit(draft(short, "S1")) }.contains("S1 unchanged"))
        assertTrue(refusal { lab.submit(draft(patient.copy(timeframe = Timeframe.H4), "S1")) }.contains("parent's candles"))
        assertTrue(refusal { lab.submit(draft(patient, "S9")) }.contains("no running strategy S9"))
        val slow = short.copy(timeframe = Timeframe.H4, maxBars = 100)
        assertTrue("such a race could not be decided", StrategyRace.fewestDays(slow, slow.copy(maxBars = 5)) > StrategyRace.MAX_DAYS)
        val worse = lab.practice(short.copy(maxBars = 2), emptyList(), "S1")
        assertTrue(worse.versus!!.own.totalR < worse.versus!!.parent.totalR)
        assertTrue(refusal { lab.submit(draft(short.copy(maxBars = 2), "S1")) }.contains("no exam yet"))
        assertTrue("without a parent it is the same bet", refusal { lab.submit(draft(short.copy(long = "change(2) < -2.6"))) }.contains("parent_id"))
        assertEquals(1, store.strategies().size)
        lab.submit(draft(patient, "S1"))
        assertTrue(refusal { lab.submit(draft(patient.copy(maxBars = 10), "S2")) }.contains("S2 still races S1"))
        assertTrue(refusal { lab.retire("S1", StrategyStepKind.RETIRED_BY_AGENT, "weak") }.contains("race decides"))
        assertTrue(strategy("S1").active)
    }

    @Test fun `two variants may race one incumbent, and every try of the family counts`() {
        market()
        lab.submit(draft())
        lab.submit(draft(patient, "S1"))
        assertEquals(2, lab.submit(draft(short.copy(maxBars = 8), "S1")).lineage?.trial)
        assertTrue(refusal { lab.submit(draft(short.copy(maxBars = 10), "S1")) }.contains("2 variants already race S1"))
        lab.retire("S3", StrategyStepKind.RETIRED_BY_AGENT, "weak")
        assertEquals("a dropped variant is still a try", 3, lab.submit(draft(short.copy(maxBars = 10), "S1")).lineage?.trial)
    }

    @Test fun `when an incumbent ends by itself the oldest variant carries on and the other races that one`() {
        market()
        lab.submit(draft())
        lab.submit(draft(patient, "S1"))
        now += hour
        lab.submit(draft(short.copy(maxBars = 8), "S1"))
        now += 100 * day
        lab.retire("S1", StrategyStepKind.RETIRED_BY_USER)
        val heir = strategy("S2")
        assertFalse(heir.racing)
        assertEquals(StrategyStatus.TRIAL, heir.status)
        assertEquals(StrategyStepKind.INHERITED, heir.steps.last().kind)
        assertEquals("its own trial starts now", now, heir.trialSince)
        assertEquals(StrategyLineage("S1", "S1", 3, "S2", now), strategy("S3").lineage)
        assertTrue("a place it did not win gives no signals", signals.isEmpty())
        assertNotNull(lab.retire("S2", StrategyStepKind.RETIRED_BY_USER))
        assertNull(strategy("S3").lineage?.rival)
    }

    @Test fun `an incumbent that ended while the app died is settled at the next look`() {
        market()
        lab.submit(draft())
        lab.submit(draft(patient, "S1"))
        store.saveStrategy(strategy("S1").copy(status = StrategyStatus.RETIRED))
        live(1)
        assertFalse(strategy("S2").racing)
        assertTrue(strategy("S2").active)
    }

    @Test fun `a regime filter enters only in the regimes named, in a test and live`() {
        market()
        val practice = lab.practice(short, coins)
        val shock = lab.practice(short.copy(regimes = listOf(MarketRegime.SHOCK)), coins)
        assertEquals(setOf(MarketRegime.SHOCK), shock.regimes.keys)
        assertTrue(practice.regimes.size > 1)
        assertEquals("entering any time knows no filter", practice.anyEntryR, shock.anyEntryR, 0.05)
        assertTrue(refusal { lab.practice(short.copy(regimes = listOf(MarketRegime.UNKNOWN)), coins) }.contains("regimes"))
        val code = StrategyCode.of(short.copy(regimes = listOf(MarketRegime.SHOCK, MarketRegime.UP, MarketRegime.UP)))
        assertEquals(listOf(MarketRegime.UP, MarketRegime.SHOCK), code.plan.regimes)
        assertFalse(code.sameAs(StrategyCode.of(short)))
    }

    private companion object {
        const val TOTAL = 6_000L
    }
}
