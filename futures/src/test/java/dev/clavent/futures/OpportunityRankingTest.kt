package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpportunityRankingTest {
    private val now = 1_700_000_000_000L
    private val gate = GateResult(true, emptyList(), emptyList(), emptyList(), Sizing(1.0, 100.0, 10.0, 2.0, 6.0, 0.1, 2.81))
    private val book = ExecutionLab.quote("AAAUSDT", now, 100.0, listOf(99.99 to 100.0), listOf(100.01 to 100.0), null)

    private fun offer(
        symbol: String = "AAAUSDT",
        context: String = "account",
    ) = ScanOffer(
        Proposal(
            "p-$symbol", Source.SCAN, symbol, Side.LONG, 100.0, 98.0, 106.0, 98.0, "trend", "test",
            emptyList(), emptyMap(), emptyList(), now, now + 60000, gate, ProposalStatus.SKIPPED, context,
        ),
        MarketRegime.UP,
        true,
    )

    private fun rows(
        symbol: String = "AAAUSDT",
        context: String = "account",
        r: Double = 1.5,
    ) = (1..12).map {
        Position(
            "x$it-$symbol", Kind.PAPER, null, symbol, Side.LONG, 100.0, 1.0, 98.0, 106.0, now - 1000, now,
            closedAt = now - 1, setup = "trend", contextId = context, pnl = r * 2, r = r,
        )
    }

    @Test fun excludesStaleSparseOrUnprofitableIdeas() {
        fun reason(
            history: List<Position>,
            quote: BookQuote? = book,
            idea: ScanOffer = offer(),
        ) = OpportunityRanking.score(idea, history, 0, quote, now).reason
        assertEquals(RankReason.SAMPLE, reason(rows().take(9) + rows(context = "other")))
        assertEquals(RankReason.SAMPLE, reason(rows().map { it.copy(portfolio = 1) }))
        assertEquals(RankReason.SAMPLE, reason(rows().map { it.copy(proposalId = "duplicate") }))
        assertEquals(RankReason.DEPTH, reason(rows(), book.copy(snapshotAt = now - 60001)))
        assertEquals(RankReason.DEPTH, reason(rows(), book.copy(sell = book.sell.copy(filledShare = 0.4))))
        assertEquals(RankReason.REGIME, reason(rows(), idea = offer().copy(regime = MarketRegime.DOWN)))
        assertEquals(RankReason.EDGE, reason(rows(r = -0.5)))
        assertEquals(RankReason.EDGE, reason(rows() + rows(r = -0.5).map { it.copy(kind = Kind.REAL, id = "r" + it.id) }))
        assertEquals(RankReason.EXPIRED, reason(rows(), idea = offer().copy(proposal = offer().proposal.copy(expiresAt = now))))
        assertEquals(RankReason.LOWER, reason(rows()))
    }

    @Test fun noWinnerWithNonpositiveEdgeAndStableTieBreak() {
        val row = OpportunityRanking.score(offer(), rows(), 0, book, now)
        val ranked = OpportunityRanking.rank(mapOf("B" to row, "A" to row))
        assertEquals(1, ranked.getValue("A").place)
        assertEquals(2, ranked.getValue("B").place)
        assertFalse(OpportunityRanking.rank(mapOf("X" to row.copy(scoreR = 0.0))).values.any { it.reason == RankReason.SELECTED })
    }

    @Test fun lastCandidateWinsAndOnlyAfterAllAnalyses() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val calls = mutableListOf<String>()
            val client =
                BinanceFutures(
                    object : Http {
                        override fun request(
                            method: String,
                            url: String,
                            headers: Map<String, String>,
                            body: String?,
                        ): HttpResponse {
                            assertEquals("GET", method)
                            assertTrue("/depth" in url)
                            assertEquals(2, calls.size)
                            return HttpResponse(200, """{"T":$now,"bids":[["99.99","100"]],"asks":[["100.01","100"]]}""")
                        }
                    },
                    { "https://testnet.binancefuture.com" },
                    { "key" to "secret" },
                    { now },
                )
            val id = client.contextId()
            val rules = { RuleSet() }
            val sync = AccountSync(client, store) { now }
            val executor = OrderExecutor(client, store, rules, { error("manual mode") }, { error("manual mode") }, {}, {}) { now }
            val cards = mutableListOf<String>()
            val f = Futures(store, client, sync, executor, rules, { 10 }, { cards += it.symbol }, { now })
            (rows("AAAUSDT", id, 0.4) + rows("BBBUSDT", id, 1.8)).forEach(store::savePosition)
            val scanner =
                Scanner(
                    market = { MarketSnapshot(it, 100.0, 100.0, 100.0, 1.0, null, null, Trend.UP, 0.0, 0.01) },
                    enabled = { true }, watchlist = { listOf("AAAUSDT", "BBBUSDT") }, intervalMin = { 60 }, limit = { 100 },
                    store = store, clock = { now }, contextId = { id }, entries = f.scanEntries, futures = f,
                    run = { prompt ->
                        val key = Regex("analysis_id=([^ .]+)").find(prompt)!!.groupValues[1]
                        val symbol = if ("AAAUSDT" in prompt) "AAAUSDT" else "BBBUSDT"
                        calls += symbol
                        val idea = offer(symbol, id)
                        store.saveProposal(idea.proposal)
                        assertTrue(f.scanEntries.stage(key, idea))
                        assertFalse(f.scanEntries.stage(key, idea))
                        assertTrue(cards.isEmpty())
                        RunResult(true, "", null)
                    },
                )
            scanner.tick()
            assertEquals(listOf("BBBUSDT"), cards)
            assertEquals(ProposalStatus.SKIPPED, store.proposal("p-AAAUSDT")!!.status)
            assertEquals(ProposalStatus.OPEN, store.proposal("p-BBBUSDT")!!.status)
            val details = store.journal(10).firstNotNullOf { ScanSummary.details(it) }
            assertEquals(listOf(2, 1), details.map { it.ranking?.place })
        }
}
