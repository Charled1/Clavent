package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ScannerTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()

    @Test fun onlyOneMatchingLiveScanCanClaimEntry() {
        val entries = ScanEntries()
        val candidate = Candidate("X", Side.LONG, "")
        entries.begin("id", candidate)
        assertFalse(entries.claim("id", "Y", Side.LONG))
        assertFalse(entries.claim("id", "X", Side.SHORT))
        assertTrue(entries.claim("id", "X", Side.LONG))
        assertFalse(entries.claim("id", "X", Side.LONG))
        entries.begin("next", candidate)
        entries.finish("next")
        assertFalse(entries.claim("next", "X", Side.LONG))
    }

    private fun snapshot(
        symbol: String = "BTCUSDT",
        trend: Trend = Trend.UP,
        btc: Double = 1.0,
    ) = MarketSnapshot(
        symbol = symbol,
        lastPrice = 100.0,
        close1h = 100.0,
        ema20_4h = 101.0,
        atr1h = 0.5,
        atr3d = 1.0,
        wick = 100.5,
        trend4h = trend,
        btc24hPct = btc,
        qtyStep = 0.01,
    )

    private fun analysis(
        id: String,
        at: Long,
    ) = JournalLine(id, at, JournalEvent.SYSTEM, Kind.PAPER, "scan analysis")

    @Test fun `a paused scan (quiet hours, refused key) loads nothing and reports why, then resumes`() =
        runBlocking {
            var loads = 0
            var pause: ScanPause? = ScanPause.QUIET_HOURS
            val seen = mutableListOf<ScanPause?>()
            val scanner =
                Scanner(
                    market = {
                        loads += 1
                        snapshot(trend = Trend.FLAT)
                    },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = InMemoryFuturesStore(),
                    run = { RunResult(true, it, null) },
                    clock = { now },
                    pause = { pause },
                    onPause = { seen += it },
                )
            scanner.tick()
            pause = ScanPause.KEY_REFUSED
            scanner.tick()
            assertEquals(0, loads)
            pause = null
            scanner.tick()
            assertEquals(1, loads)
            assertEquals(listOf(ScanPause.QUIET_HOURS, ScanPause.KEY_REFUSED, null), seen)
        }

    @Test fun `a failing scan run is reported once per failure streak (A3)`() =
        runBlocking {
            var ok = false
            var clock = now
            val failures = mutableListOf<String>()
            val scanner =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 1 },
                    limit = { 24 },
                    store = InMemoryFuturesStore(),
                    run = { RunResult(ok, "scan needs the dsh engine", null) },
                    clock = { clock },
                    onRunFailed = { failures += it },
                )
            assertTrue(scanner.prefilter(snapshot()) != null)
            repeat(2) {
                scanner.tick()
                clock += 120_000
            }
            assertEquals(listOf("scan needs the dsh engine"), failures)
            ok = true
            scanner.tick()
            clock += 120_000
            ok = false
            scanner.tick()
            assertEquals(2, failures.size)
        }

    @Test fun `flat trend yields no candidate and no model call`() =
        runBlocking {
            var runs = 0
            val scanner =
                Scanner(
                    market = { snapshot(trend = Trend.FLAT) },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = InMemoryFuturesStore(),
                    run =
                        { prompt ->
                            runs += 1
                            RunResult(true, prompt, null)
                        },
                    clock = { now },
                )
            assertNull(scanner.prefilter(snapshot(trend = Trend.FLAT)))
            scanner.tick()
            assertEquals(0, runs)
        }

    @Test fun `an app restart does not begin a pass before its time`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            var time = now
            var runs = 0

            fun started() =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = store,
                    run =
                        {
                            runs += 1
                            RunResult(true, "", null)
                        },
                    clock = { time },
                )
            started().tick()
            time += 20 * 60_000L
            started().tick()
            assertEquals("the last pass is remembered", 1, runs)
            time += 40 * 60_000L
            started().tick()
            assertEquals(2, runs)
        }

    @Test fun `long candidate requires non negative btc`() {
        val scanner =
            Scanner(
                market = { null },
                enabled = { true },
                watchlist = { emptyList() },
                intervalMin = { 60 },
                limit = { 24 },
                store = InMemoryFuturesStore(),
                run = { RunResult(true, "", null) },
                clock = { now },
            )
        assertNull(scanner.prefilter(snapshot(btc = -0.01)))
        assertEquals(Side.LONG, scanner.prefilter(snapshot(btc = 0.0))!!.side)
        assertEquals(Side.SHORT, scanner.prefilter(snapshot(trend = Trend.DOWN, btc = -5.0))!!.side)
    }

    @Test fun `daily analysis limit stops model calls`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { appendJournal(analysis("today", now)) }
            var runs = 0
            val scanner =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 1 },
                    store = store,
                    run =
                        {
                            runs += 1
                            RunResult(true, "", null)
                        },
                    clock = { now },
                )
            scanner.tick()
            assertEquals(0, runs)
        }

    @Test fun `analysis quota is scoped to account context`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { appendJournal(analysis("other", now).copy(contextId = "other")) }
            var runs = 0
            val scanner =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 1 },
                    store = store,
                    run =
                        {
                            runs += 1
                            RunResult(true, "", null)
                        },
                    clock = { now },
                    contextId = { "ctx" },
                )
            scanner.tick()
            assertEquals(1, runs)
            assertEquals(1, scanner.analysesToday())
        }

    @Test fun `scan paper result consumes the scanner reservation exactly once`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val scanner =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 1 },
                    store = store,
                    run =
                        { prompt ->
                            val reservation = Regex("analysis_id=([^ .]+)").find(prompt)!!.groupValues[1]
                            val position =
                                Position(
                                    "scan-paper",
                                    Kind.PAPER,
                                    null,
                                    "BTCUSDT",
                                    Side.LONG,
                                    100.0,
                                    1.0,
                                    95.0,
                                    110.0,
                                    now,
                                    now,
                                )
                            assertTrue(store.savePaperAnalysis(position, 1, reservation))
                            RunResult(true, "ok", null)
                        },
                    clock = { now },
                )
            scanner.tick()
            assertEquals(1, scanner.analysesToday())
            assertEquals(1, store.positions(Kind.PAPER, true).size)
            assertFalse(store.journal(10).any { it.text == SCAN_ANALYSIS_TEXT })
        }

    @Test fun `paper positions count toward the scanner limit`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(
                        Position("paper", Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, now, now),
                    )
                }
            var runs = 0
            val scanner =
                Scanner(
                    market = { snapshot() },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 1 },
                    store = store,
                    run =
                        {
                            runs += 1
                            RunResult(true, "", null)
                        },
                    clock = { now },
                )
            scanner.tick()
            assertEquals(0, runs)
        }

    @Test fun `scan off or interval not due does nothing`() =
        runBlocking {
            var current = now
            var marketCalls = 0
            var enabled = false
            var runs = 0
            val scanner =
                Scanner(
                    market =
                        {
                            marketCalls += 1
                            snapshot()
                        },
                    enabled = { enabled },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = InMemoryFuturesStore(),
                    run =
                        {
                            runs += 1
                            RunResult(true, "", null)
                        },
                    clock = { current },
                )
            scanner.tick()
            assertEquals(0, marketCalls)
            enabled = true
            scanner.tick()
            assertEquals(1, runs)
            current += 30 * 60_000L
            scanner.tick()
            assertEquals(1, marketCalls)
        }

    @Test fun `unknownSymbolIsSkipped and other symbols continue`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val prompts = mutableListOf<String>()
            val scanner =
                Scanner(
                    market = { symbol -> if (symbol == "BADUSDT") null else snapshot(symbol) },
                    enabled = { true },
                    watchlist = { listOf("BADUSDT", "BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = store,
                    run =
                        { prompt ->
                            prompts += prompt
                            RunResult(true, "ok", null)
                        },
                    clock = { now },
                )
            scanner.tick()
            assertEquals(1, prompts.size)
            assertTrue(prompts.single().contains("vadeli-analiz"))
            assertTrue(prompts.single().contains("BTCUSDT"))
            assertTrue(store.journal(10).any { it.text.contains("unknown symbol", ignoreCase = true) })
        }

    private fun scanner(
        store: FuturesStore,
        market: suspend (String) -> MarketSnapshot?,
        symbols: List<String>,
        enabled: Boolean = true,
        limit: Int = 24,
        beforeTick: suspend () -> Unit = {},
    ) = Scanner(
        market = market,
        enabled = { enabled },
        watchlist = { symbols },
        intervalMin = { 60 },
        limit = { limit },
        store = store,
        run = { RunResult(true, "ok", null) },
        clock = { now },
        beforeTick = beforeTick,
    )

    private fun summary(store: FuturesStore) = store.journal(50).mapNotNull { ScanSummary.parse(it) }

    @Test fun beforeTickRunsWhenEnabled() =
        runBlocking {
            var calls = 0
            scanner(InMemoryFuturesStore(), { snapshot(it) }, listOf("BTCUSDT"), beforeTick = { calls++ }).tick()
            assertEquals(1, calls)
        }

    @Test fun beforeTickSkippedWhenDisabled() =
        runBlocking {
            var calls = 0
            scanner(InMemoryFuturesStore(), { snapshot(it) }, listOf("BTCUSDT"), enabled = false, beforeTick = { calls++ }).tick()
            assertEquals(0, calls)
        }

    @Test fun summaryCountsScannedAndCandidates() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val market: suspend (String) -> MarketSnapshot? = { symbol ->
                when (symbol) {
                    "BADUSDT" -> null
                    "FLATUSDT" -> snapshot(symbol, trend = Trend.FLAT)
                    else -> snapshot(symbol)
                }
            }
            scanner(store, market, listOf("BADUSDT", "FLATUSDT", "BTCUSDT")).tick()
            assertEquals(listOf(2 to 1), summary(store))
        }

    @Test fun summaryWrittenWhenLimitStopsLoop() =
        runBlocking {
            val store = InMemoryFuturesStore()
            scanner(store, { snapshot(it) }, listOf("BTCUSDT", "ETHUSDT"), limit = 0).tick()
            assertEquals(listOf(0 to 0), summary(store))
        }

    @Test fun parseRejectsOtherLines() {
        assertEquals(null, ScanSummary.parse(analysis("scan-unknown-1", now)))
    }

    @Test fun `analyses are counted per Istanbul day`() {
        val store =
            InMemoryFuturesStore().apply {
                appendJournal(analysis("old", Instant.parse("2026-11-25T20:59:00Z").toEpochMilli()))
                appendJournal(analysis("today", Instant.parse("2026-11-25T21:00:00Z").toEpochMilli()))
            }
        val scanner =
            Scanner(
                market = { null },
                enabled = { true },
                watchlist = { emptyList() },
                intervalMin = { 60 },
                limit = { 24 },
                store = store,
                run = { RunResult(true, "", null) },
                clock = { now },
            )
        assertEquals(1, scanner.analysesToday())
        assertFalse(scanner.analysesToday() == 2)
    }

    @Test fun summaryReusesSlotForSameMinuteOfDay() =
        runBlocking {
            val store = InMemoryFuturesStore()
            var t = now
            val s =
                Scanner(
                    market = { snapshot(it) },
                    enabled = { true },
                    watchlist = { listOf("BTCUSDT") },
                    intervalMin = { 60 },
                    limit = { 24 },
                    store = store,
                    run = { RunResult(true, "ok", null) },
                    clock = { t },
                )
            s.tick()
            t += 24 * 3_600_000L
            s.tick()
            assertEquals(1, summary(store).size)
        }
}
