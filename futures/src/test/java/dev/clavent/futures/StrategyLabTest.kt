package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

/** The lab and the live runner on a made-up market whose behaviour is known. */
class StrategyLabTest {
    private val hour = Timeframe.H1.millis
    private val coins = listOf("ETHUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT")
    private val store = InMemoryFuturesStore()
    private val market = HashMap<String, List<Candle>>()
    private var now = TOTAL * hour + 60_000
    private var offline = false
    private val steps = mutableListOf<StrategyStepKind>()
    private val signals = mutableListOf<StrategyTrade>()
    private val history =
        CandleHistory({ symbol, _, limit, end ->
            if (offline) throw BinanceError.Network()
            val rows = market[symbol] ?: throw BinanceError.Rejected(-1121, "Invalid symbol.")
            rows.filter { it.openTime <= minOf(end ?: Long.MAX_VALUE, now) }.takeLast(limit)
        }, { now })
    private val lab = StrategyLab(store, history, { 0.001 }, { now }, { _, step -> steps += step.kind })
    private val runner = StrategyRunner(store, lab, history, { 0.001 }, { now }, { _, trade -> signals += trade })

    /**
     * A random walk in which a candle that closes 3 % lower is followed by a rise of [bounce] over the next six, up to
     * candle [until]. That is the pattern a dip-buying rule can find.
     */
    private fun series(
        seed: Int,
        bounce: Double,
        until: Int = Int.MAX_VALUE,
        count: Int = TOTAL.toInt() + 3_000,
    ): List<Candle> {
        val random = Random(seed)
        var price = 100.0
        var rising = 0
        return List(count) { i ->
            val open = price
            val dip = rising == 0 && random.nextDouble() < 0.03
            val drift = if (rising > 0 && i < until) bounce / 6 else 0.0
            price *= 1 + drift + (random.nextDouble() - 0.5) * 0.008 - if (dip) 0.035 else 0.0
            rising = if (dip) 6 else (rising - 1).coerceAtLeast(0)
            Candle(i * hour, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 1.0)
        }
    }

    private fun market(
        bounce: Double,
        until: Int = Int.MAX_VALUE,
        seed: Int = 1,
    ) = coins.forEachIndexed { i, coin -> market[coin] = series(seed * 100 + i, bounce, until) }

    private val dip = StrategyPlan(Timeframe.H1, long = "change(2) < -2.5", stopAtr = 2.0, targetR = 1.5, maxBars = 8)

    private fun draft(
        plan: StrategyPlan = dip,
        name: String = "Dipten dönüş",
    ) = StrategyDraft(name, "Sert düşüşten sonra alır.", "Panik satışı geri döner.", plan, coins)

    private fun refusal(block: () -> Unit) = assertThrows(StrategyRuleException::class.java) { block() }.message.orEmpty()

    private fun live(hours: Int) =
        repeat(hours) {
            now += hour
            runBlocking { runner.tick() }
        }

    @Test fun `a real pattern is found, passes the sealed exam and goes on trial`() {
        market(bounce = 0.03)
        val practice = lab.practice(dip, coins)
        assertNull(practice.notReady, practice.notReady)
        assertTrue(practice.score.avgR > practice.anyEntryR + 0.2)
        assertTrue(practice.periods.all { it.avgR > 0 })
        assertEquals(coins.toSet(), practice.coins.keys)
        assertEquals(practice.score.trades, practice.exits.values.sum())

        val strategy = lab.submit(draft())
        assertEquals("S1", strategy.id)
        assertEquals(StrategyStatus.TRIAL, strategy.status)
        assertEquals(listOf(StrategyStepKind.PASSED), steps)
        assertTrue(strategy.exam.sealed.trades >= StrategyLab.MIN_SEALED)
        assertEquals(practice.score, strategy.exam.practice)
        assertEquals(practice.diagnostics, strategy.exam.diagnostics)
        assertEquals(strategy, store.strategies().single())
    }

    @Test fun `nothing the agent sees depends on the sealed part`() {
        market(bounce = 0.03)
        val before = lab.practice(dip, coins)
        val seal = (before.sealedFrom / hour).toInt()
        market.replaceAll { _, rows -> rows.mapIndexed { i, c -> if (i < seal) c else c.copy(open = 1.0, high = 1.1, low = 0.9, close = 1.0) } }
        val other = StrategyLab(store, CandleHistory({ s, _, n, end -> market.getValue(s).filter { it.openTime <= minOf(end ?: now, now) }.takeLast(n) }, { now }), { 0.001 }, { now })
        val after = other.practice(dip, coins)
        assertEquals(before.score, after.score)
        assertEquals(before.anyEntryR, after.anyEntryR, 1e-12)
        assertEquals(before.periods, after.periods)
        assertEquals(before.diagnostics, after.diagnostics)
    }

    @Test fun `a pattern that stopped working fails the exam and is kept as refused`() {
        market(bounce = 0.03, until = (TOTAL - 4_500 * 0.3).toInt())
        val strategy = lab.submit(draft())
        assertEquals(StrategyStatus.REFUSED, strategy.status)
        assertTrue(strategy.steps.single().kind in setOf(StrategyStepKind.FAILED_LOSS, StrategyStepKind.FAILED_NO_EDGE))
        assertTrue(refusal { lab.submit(draft(name = "Yeniden")) }.contains("already had its exam"))
        live(5)
        assertTrue("a refused strategy never trades", store.strategyTrades().isEmpty())
    }

    @Test fun `a rule that only rides the market's rise is no strategy`() {
        coins.forEachIndexed { i, coin ->
            val random = Random(i)
            var price = 100.0
            market[coin] =
                List(TOTAL.toInt() + 10) {
                    val open = price
                    price *= 1.002 + (random.nextDouble() - 0.5) * 0.01
                    Candle(it * hour, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 1.0)
                }
        }
        val plan = dip.copy(long = "hour < 6 and close > 0", maxBars = 6)
        val practice = lab.practice(plan, coins)
        assertTrue("it earns in a rising market", practice.score.avgR > 0)
        assertEquals(practice.anyEntryR, practice.score.avgR, 0.15)
    }

    @Test fun `random prices rarely give an exam, and never a proven strategy at once`() {
        var exams = 0
        for (seed in 1..20) {
            market(bounce = 0.0, seed = seed)
            val fresh = StrategyLab(InMemoryFuturesStore(), CandleHistory({ s, _, n, end -> market.getValue(s).filter { it.openTime <= minOf(end ?: now, now) }.takeLast(n) }, { now }), { 0.001 }, { now })
            if (fresh.practice(dip, coins).notReady == null) exams++
        }
        assertTrue("$exams of 20 random markets were worth an exam", exams <= 3)
    }

    @Test fun `weak practice, copies and lack of room cost no exam`() {
        market(bounce = 0.03)
        assertTrue(refusal { lab.submit(draft(dip.copy(long = "change(2) < -2.5 and hour == 5"))) }.contains("practice trades"))
        assertTrue(refusal { lab.submit(draft(dip.copy(long = null, short = dip.long))) }.contains("no exam yet"))
        assertTrue(refusal { lab.submit(draft(dip.copy(long = "close >> 1"))) }.startsWith("long:"))
        assertTrue(refusal { lab.submit(draft(dip.copy(long = null))) }.contains("long rule, a short rule or both"))
        assertTrue(refusal { lab.submit(draft(dip.copy(stopAtr = 50.0))) }.contains("stop_atr"))
        assertTrue(refusal { lab.submit(draft(name = " ")) }.contains("name"))
        assertTrue(store.strategies().isEmpty())

        lab.submit(draft())
        assertTrue(refusal { lab.submit(draft(dip.copy(long = "CHANGE(2) < -2.50"))) }.contains("same rule"))
        assertTrue(refusal { lab.submit(draft(dip.copy(long = "change(2) < -2.6"))) }.contains("same bet as S1"))
        assertEquals(1, store.strategies().size)
    }

    @Test fun `unknown and young coins are left out and named`() {
        market(bounce = 0.03)
        market["NEWUSDT"] = market.getValue("ETHUSDT").filter { it.openTime > (TOTAL - 200) * hour }
        val practice = lab.practice(dip, coins + "NEWUSDT" + "nopeusdt")
        assertEquals(coins, practice.symbols)
        assertEquals(listOf("NEWUSDT", "NOPEUSDT"), practice.missing)
        assertTrue(refusal { lab.practice(dip, listOf("NOPEUSDT")) }.contains("not enough candle history"))
        assertTrue(refusal { lab.practice(dip, emptyList()) }.contains("no coins"))
    }

    @Test fun `live trades prove a strategy, and only then do its signals reach the user`() {
        market(bounce = 0.03)
        val strategy = lab.submit(draft())
        live(1)
        assertTrue(signals.isEmpty())
        live(600)
        val proven = store.strategies().single()
        val trades = store.strategyTrades(strategy.id)
        assertEquals(StrategyStatus.PROVEN, proven.status)
        assertEquals(listOf(StrategyStepKind.PASSED, StrategyStepKind.PROVEN), steps)
        assertTrue(proven.steps.last().trades >= StrategyJudge.MIN_LIVE)
        assertTrue("only trades after it was made count", trades.all { it.entryAt > strategy.createdAt })
        assertTrue(signals.isNotEmpty())
        assertTrue(signals.all { it.open && it.entryAt >= proven.steps.last().at - hour })
    }

    @Test fun `a phone that slept makes the same trades as one that stayed awake`() {
        market(bounce = 0.03)
        lab.submit(draft())
        live(200)
        val awake = store.strategyTrades()

        val other = InMemoryFuturesStore().apply { saveStrategy(store.strategies().single().copy(judged = emptyMap(), steps = emptyList())) }
        val sleeper = StrategyRunner(other, StrategyLab(other, history, { 0.001 }, { now }), history, { 0.001 }, { now })
        runBlocking { sleeper.tick() }
        val known = awake.filter { !it.open }
        assertTrue(known.size > 5)
        val later = other.strategyTrades().filter { !it.open }
        assertEquals(known.map { it.id to it.reason }, later.map { it.id to it.reason })
        known.zip(later) { a, b -> assertEquals(a.r, b.r, 1e-6) }
    }

    @Test fun `a lost connection loses no signal`() {
        market(bounce = 0.03)
        lab.submit(draft())
        live(50)
        val judged = store.strategies().single().judged
        offline = true
        live(30)
        assertEquals(judged, store.strategies().single().judged)
        offline = false
        live(1)
        assertTrue(store.strategies().single().judged.values.all { it == StrategyRunner.lastClosed(now, Timeframe.H1) })
    }

    @Test fun `nothing is asked from the exchange while no candle closed`() {
        market(bounce = 0.03)
        lab.submit(draft())
        live(1)
        offline = true
        now += 10 * 60_000
        runBlocking { runner.tick() }
        assertEquals(StrategyStatus.TRIAL, store.strategies().single().status)
    }

    @Test fun `a pattern that dies on live prices ends the strategy`() {
        market(bounce = 0.03, until = TOTAL.toInt())
        lab.submit(draft())
        live(1_500)
        val ended = store.strategies().single()
        assertEquals(StrategyStatus.RETIRED, ended.status)
        assertTrue(ended.steps.last().kind in setOf(StrategyStepKind.RETIRED_LOSS, StrategyStepKind.RETIRED_DRAWDOWN))
        assertNotNull(ended.endedAt)
        val trades = store.strategyTrades().size
        live(50)
        assertEquals("a retired strategy stops trading", trades, store.strategyTrades().size)
    }

    @Test fun `the agent or the user can end a strategy once`() {
        market(bounce = 0.03)
        lab.submit(draft())
        val ended = lab.retire("S1", StrategyStepKind.RETIRED_BY_USER, " ")!!
        assertEquals(StrategyStatus.RETIRED, ended.status)
        assertNull(ended.steps.last().note)
        assertNull(lab.retire("S1", StrategyStepKind.RETIRED_BY_AGENT, "again"))
        assertNull(lab.retire("S9", StrategyStepKind.RETIRED_BY_AGENT, "unknown"))
        assertFalse(store.strategies().single().active)
    }

    @Test fun `a trade still open when its strategy ends is closed without a result`() {
        market(bounce = 0.03)
        lab.submit(draft())
        while (store.strategyTrades().none { it.open }) live(1)
        val score = StrategyScore.of(store.strategyTrades())
        lab.retire("S1", StrategyStepKind.RETIRED_BY_USER)
        val trades = store.strategyTrades()
        assertTrue(trades.none { it.open })
        assertTrue(trades.any { it.reason == StrategyExit.UNKNOWN && it.exitAt == now })
        assertEquals("it does not count", score, StrategyScore.of(trades))
        assertNull("a late look adds nothing", lab.judge("S1", mapOf("ETHUSDT" to now), listOf(trades.first().copy(entryAt = now))))
        assertEquals(trades.size, store.strategyTrades().size)
    }

    private companion object {
        const val TOTAL = 6_000L
    }
}
