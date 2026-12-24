package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyWorkshopTest {
    private val hour = 60 * 60_000L
    private val store = InMemoryFuturesStore()
    private var now = 1_000 * hour
    private var lastRun = 0L
    private var enabled = true
    private val prompts = mutableListOf<String>()
    private var answer: suspend () -> RunResult = { RunResult(true, "nothing good enough", null) }
    private val lab = StrategyLab(store, CandleHistory({ _, _, _, _ -> emptyList() }, { now }), { 0.001 }, { now })
    private val workshop =
        StrategyWorkshop(store, lab, { enabled }, { lastRun }, { lastRun = it }, { now }) { prompt ->
            prompts += prompt
            answer()
        }

    private fun running(count: Int) =
        repeat(count) { i ->
            val score = StrategyScore(30, 0.3, 0.5, 0.1, 3.0)
            store.saveStrategy(
                Strategy(
                    "S$i", "n", "h", "i", StrategyPlan(Timeframe.H1, "close > open", null, 2.0, 2.0, 10), listOf("BTCUSDT"),
                    StrategyStatus.TRIAL, now, StrategyExam(0, 1, 2, score, score, 0.0, listOf(0.0), listOf(0.0)), emptyList(),
                ),
            )
        }

    @Test fun `the search is due once a day while scanning is on and there is room`() =
        runBlocking {
            assertTrue(workshop.due())
            workshop.search()
            assertEquals(1, prompts.size)
            assertEquals(StrategyWorkshop.State.Idle, workshop.state.value)
            assertFalse(workshop.due())
            now += 24 * hour
            assertTrue(workshop.due())
            enabled = false
            assertFalse(workshop.due())
            enabled = true
            running(StrategyWorkshop.ENOUGH)
            assertFalse("enough strategies run already", workshop.due())
        }

    @Test fun `with enough strategies it returns weekly, and only for one that has shown its weakness`() =
        runBlocking {
            running(StrategyWorkshop.ENOUGH)
            workshop.search()
            now += 7 * 24 * hour
            assertFalse("no live trades to learn from", workshop.due())
            store.saveStrategyTrades(
                List(StrategyJudge.MIN_LIVE) {
                    StrategyTrade("S0", "BTCUSDT", Side.LONG, it * hour, 100.0, 98.0, 104.0, 0.1, it * hour + 1, 100.0, StrategyExit.TIME)
                },
            )
            assertTrue(workshop.due())
            now -= hour
            assertFalse("not yet a week", workshop.due())
            now += hour
            val racer = store.strategies().first().copy(id = "S7", lineage = StrategyLineage("S0", "S0", 1, "S0", now))
            store.saveStrategy(racer)
            assertFalse("a variant races it already", workshop.due())
            store.saveStrategy(store.strategies().first { it.id == "S1" }.copy(status = StrategyStatus.RETIRED))
            assertTrue("a racing variant is no strategy of its own", workshop.due())
        }

    @Test fun `a search that failed says so and is tried again after a few hours`() =
        runBlocking {
            answer = { RunResult(false, "no model", null) }
            workshop.search()
            assertEquals(StrategyWorkshop.State.Failed("no model"), workshop.state.value)
            assertFalse(workshop.due())
            now += 3 * hour
            assertTrue(workshop.due())
            answer = { error("engine is gone") }
            workshop.search()
            assertEquals(StrategyWorkshop.State.Failed("engine is gone"), workshop.state.value)
        }

    @Test fun `a second tap while it works starts nothing`() =
        runBlocking {
            val gate = CompletableDeferred<RunResult>()
            answer = { gate.await() }
            val first = launch { workshop.search() }
            yield()
            assertEquals(StrategyWorkshop.State.Working(now), workshop.state.value)
            assertFalse(workshop.due())
            workshop.search()
            assertEquals(1, prompts.size)
            gate.complete(RunResult(true, "", null))
            first.join()
            assertEquals(StrategyWorkshop.State.Idle, workshop.state.value)
        }

    @Test fun `the workshop can neither propose nor order`() {
        assertTrue(FUTURES_TOOLS.containsAll(StrategyWorkshop.TOOLS))
        assertTrue(StrategyWorkshop.TOOLS.none { it.contains("propose") || it.contains("paper") || it.contains("order") })
        assertTrue("a scan spends no exam", "mcp__phone__futures_strategy" !in FUTURES_SCAN_TOOLS)
    }
}
