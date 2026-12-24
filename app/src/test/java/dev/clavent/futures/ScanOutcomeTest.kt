package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** H2: every scanned coin leaves its outcome (why it was dropped, or what became of the candidate). */
class ScanOutcomeTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()

    private fun snapshot(
        symbol: String = "BTCUSDT",
        trend: Trend? = Trend.UP,
        btc: Double? = 1.0,
        close: Double = 100.0,
        ema: Double = 101.0,
        atr: Double? = 0.5,
    ) = MarketSnapshot(symbol, 100.0, close, ema, atr, 1.0, 100.5, trend, btc, 0.01)

    private fun scanner(
        store: FuturesStore = InMemoryFuturesStore(),
        market: suspend (String) -> MarketSnapshot? = { snapshot(it) },
        symbols: List<String> = listOf("BTCUSDT"),
        limit: Int = 24,
        run: suspend (String) -> RunResult = { RunResult(true, "ok", null) },
    ) = Scanner(market, { true }, { symbols }, { 60 }, { limit }, store, run, { now })

    private fun proposal(
        symbol: String,
        status: ProposalStatus,
        blocks: List<Finding> = emptyList(),
        at: Long = now,
    ) = Proposal(
        "p-$symbol-$at", Source.SCAN, symbol, Side.LONG, 100.0, 95.0, 110.0, 94.0, "trend", "reason",
        emptyList(), emptyMap(), emptyList(), at, at + 1,
        GateResult(blocks.isEmpty(), blocks, emptyList(), emptyList(), null), status,
    )

    private fun details(store: FuturesStore) = store.journal(50).firstNotNullOf { ScanSummary.details(it) }

    @Test fun screenNamesEachPrefilterReason() {
        val s = scanner()
        assertEquals(Screened.Rejected(ScanOutcome.TREND_FLAT), s.screen(snapshot(trend = Trend.FLAT)))
        assertEquals(Screened.Rejected(ScanOutcome.TREND_FLAT), s.screen(snapshot(trend = null)))
        assertEquals(Screened.Rejected(ScanOutcome.BTC_DOWN, listOf("-1.00")), s.screen(snapshot(btc = -1.0)))
        assertEquals(Screened.Rejected(ScanOutcome.BAD_EMA), s.screen(snapshot(ema = 0.0)))
        assertEquals(Screened.Rejected(ScanOutcome.FAR_FROM_EMA, listOf("9.09", "3")), s.screen(snapshot(close = 100.0, ema = 110.0)))
        assertEquals(Screened.Rejected(ScanOutcome.NO_ATR), s.screen(snapshot(atr = null)))
        val candidate = s.screen(snapshot(trend = Trend.DOWN))
        assertEquals(Side.SHORT, (candidate as Screened.Pass).candidate.side)
    }

    @Test fun prefilterDecisionsMatchScreen() {
        val s = scanner()
        assertNull(s.prefilter(snapshot(btc = -1.0)))
        assertEquals(Side.LONG, s.prefilter(snapshot())!!.side)
    }

    @Test fun summaryListsEveryCoinWithItsOutcome() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val market: suspend (String) -> MarketSnapshot? = { symbol ->
                when (symbol) {
                    "BADUSDT" -> null
                    "FLATUSDT" -> snapshot(symbol, trend = Trend.FLAT)
                    else -> snapshot(symbol)
                }
            }
            val run: suspend (String) -> RunResult = { prompt ->
                when {
                    "ETHUSDT" in prompt -> store.saveProposal(proposal("ETHUSDT", ProposalStatus.SKIPPED, listOf(Finding("R8a", "full"))))
                    "SOLUSDT" in prompt -> store.saveProposal(proposal("SOLUSDT", ProposalStatus.OPEN))
                    "XRPUSDT" in prompt ->
                        store.saveProposal(proposal("XRPUSDT", ProposalStatus.BLOCKED, listOf(Finding("R8b", "x"), Finding("R1", "y"))))
                }
                if ("ADAUSDT" in prompt) RunResult(false, "boom", null) else RunResult(true, "ok", null)
            }
            // An older proposal for BTC must not count as this scan's result.
            store.saveProposal(proposal("BTCUSDT", ProposalStatus.OPEN, at = now - 60_000))
            scanner(store, market, listOf("BADUSDT", "FLATUSDT", "BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT"), run = run).tick()
            assertEquals(
                listOf(
                    ScanCoin("BADUSDT", ScanOutcome.NO_DATA),
                    ScanCoin("FLATUSDT", ScanOutcome.TREND_FLAT),
                    ScanCoin("BTCUSDT", ScanOutcome.NO_SETUP),
                    ScanCoin("ETHUSDT", ScanOutcome.PAPER, listOf("R8a")),
                    ScanCoin("SOLUSDT", ScanOutcome.PROPOSED),
                    ScanCoin("XRPUSDT", ScanOutcome.BLOCKED, listOf("R8b", "R1")),
                    ScanCoin("ADAUSDT", ScanOutcome.FAILED),
                ),
                details(store),
            )
            assertEquals(listOf(6 to 5), store.journal(50).mapNotNull { ScanSummary.parse(it) })
        }

    @Test fun limitRecordsHowManyCoinsWereNotScanned() =
        runBlocking {
            val store = InMemoryFuturesStore()
            scanner(store, symbols = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT"), limit = 1).tick()
            assertEquals(
                listOf(ScanCoin("BTCUSDT", ScanOutcome.NO_SETUP), ScanCoin("", ScanOutcome.LIMIT, listOf("2"))),
                details(store),
            )
        }

    @Test fun oldSummaryLinesStillParseWithoutDetails() {
        val line = JournalLine(ScanSummary.PREFIX + "0-1", now, JournalEvent.SYSTEM, Kind.PAPER, "scan-summary scanned=2 candidates=1")
        assertEquals(2 to 1, ScanSummary.parse(line))
        assertEquals(emptyList<ScanCoin>(), ScanSummary.details(line))
    }

    @Test fun feedScanItemCarriesDetails() =
        runBlocking {
            val store = InMemoryFuturesStore()
            scanner(store, market = { snapshot(it, trend = Trend.FLAT) }).tick()
            val scan = futuresFeed(emptyList(), emptyList(), store.journal(50), null).single() as FeedItem.Scan
            assertEquals(listOf(ScanCoin("BTCUSDT", ScanOutcome.TREND_FLAT)), scan.details)
        }
}
