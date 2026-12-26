package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticEntryTest {
    @Test fun lossBudgetNeverGrowsAndShrinksAfterLosses() {
        val account = AccountState(100.0, 100.0, 0, 0, null, 0, 0, emptySet())
        val rules = RuleSet(r6RiskPct = 4.0, h4DailyLossPct = 10.0)

        fun risk(state: AccountState) = OrderGate.riskAdjusted(state, rules).r6RiskPct
        assertEquals(4.0, risk(account.copy(equity = 120.0)), 0.0)
        assertEquals(2.0, risk(account.copy(consecutiveLosses = 1)), 0.0)
        assertEquals(1.0, risk(account.copy(equity = 92.5)), 0.0)
        assertEquals(0.0, risk(account.copy(equity = 90.0)), 0.0)
    }

    @Test fun oneLimitOnlyAfterFreshChecks() =
        runBlocking {
            val now = 1_700_000_000_000L
            var submissions = 0
            val http =
                object : Http {
                    override fun request(
                        method: String,
                        url: String,
                        headers: Map<String, String>,
                        body: String?,
                    ): HttpResponse {
                        val reply =
                            when {
                                "/depth" in url -> """{"T":$now,"bids":[["10.359","1000"]],"asks":[["10.361","1000"]]}"""
                                "positionSide/dual" in url -> """{"dualSidePosition":false}"""
                                "symbolConfig" in url -> """[{"symbol":"LINKUSDT","marginType":"CROSSED","leverage":10}]"""
                                "/v1/order" in url && method == "POST" -> {
                                    submissions++
                                    assertTrue("goodTillDate=${now + 73 * 60_000L}" in (body.orEmpty() + url))
                                    assertTrue("type=LIMIT" in (body.orEmpty() + url))
                                    "{}"
                                }
                                "/v1/order" in url -> """{"orderId":12,"status":"NEW","executedQty":"0","avgPrice":"0"}"""
                                // What the judges are shown.
                                "/klines" in url -> """[[${now - 3_600_000},"10.3","10.5","10.2","10.36","10",${now - 1},"100",5,"5","50","0"]]"""
                                "/premiumIndex" in url -> """{"symbol":"LINKUSDT","markPrice":"10.36","time":$now}"""
                                "/ticker/24hr" in url -> """{"priceChangePercent":"1.0"}"""
                                "/fundingRate" in url || "/fundingInfo" in url || "/openInterest" in url -> "[]"
                                else -> error(url.substringBefore('?'))
                            }
                        return HttpResponse(200, reply)
                    }
                }
            val client = BinanceFutures(http, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
            val rules = RuleSet(leverage = 10, r8bMinRr = 2.4)
            val account = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
            val input = GateInput("LINKUSDT", Side.SHORT, 10.36, 10.50, 9.95, 10.40, Trend.DOWN, 0.115, null, 10.447, 1.0, 0.01)
            val gate = OrderGate.check(input, account, rules, now = now)
            val reduced = OrderGate.check(input, account.copy(consecutiveLosses = 1), rules, now = now)
            assertTrue(reduced.sizing!!.qty < gate.sizing!!.qty)
            assertTrue(reduced.sizing!!.risk <= 19.4 * rules.r6RiskPct / 200.0)
            val proposal =
                Proposal(
                    "p1", Source.SCAN, "LINKUSDT", Side.SHORT, 10.36, 10.50, 9.95, 10.40, "trend", "test",
                    emptyList(), emptyMap(), emptyList(), now, now + 60_000, gate, ProposalStatus.OPEN, client.contextId(),
                )
            val store = InMemoryFuturesStore()
            store.saveProposal(proposal)
            val mark = ExecutionMark("LINKUSDT", 10.36, now)
            val market = GateInputData(10.36, 0.115, null, 10.447, Trend.DOWN, 1.0, 0.01, executionMark = mark)
            val events = mutableListOf<OrderEvent>()
            val executor = OrderExecutor(client, store, { rules }, { account }, { market }, {}, { events += it }) { now }
            client.withSnapshot { scoped, id ->
                assertNull(executor.executeScan(proposal, scoped) { false })
                assertNull(executor.executeScan(proposal.copy(source = Source.CHAT), scoped) { true })
                assertNull(executor.executeScan(proposal.copy(contextId = "other"), scoped) { true })
                var checks = 0
                assertEquals(ExecResult.Cancelled, executor.executeScan(proposal, scoped) { ++checks == 1 })
                assertEquals(0, submissions)
                val next = proposal.copy(id = "p2", waitMinutes = 73)
                store.saveProposal(next)
                val result = executor.executeScan(next, scoped) { it == id }
                assertTrue(result.toString(), result is ExecResult.Waiting)
                assertEquals(now + 73 * 60_000L, store.proposal(next.id)?.pendingUntil)
                executor.executeScan(next, scoped) { true }
                assertEquals(1, submissions)
                assertEquals(OrderEvent.AutomaticEntryPending, events.single())
            }
            val context = client.contextId()
            val f = Futures(store, client, AccountSync(client, store) { now }, executor, { rules }, { 20 }, { error("no card") }, { now })
            f.autoEntryEnabled = { it == context }
            val offers =
                listOf("OTHERUSDT", "LINKUSDT").map { symbol ->
                    val p = proposal.copy(id = "rank-$symbol", symbol = symbol, status = ProposalStatus.SKIPPED, waitMinutes = 73)
                    store.saveProposal(p)
                    ScanOffer(p, MarketRegime.DOWN, true)
                }
            var yes = 2
            var asked = 0
            f.askJudge = { """{"vote":"${if (asked++ % 4 < yes) "yes" else "no"}","reason":"x"}""" }
            assertEquals(RankReason.VOTED_DOWN, f.rankScan(offers) { true }.getValue("LINKUSDT").reason)
            assertEquals(1, submissions)
            offers.forEach { store.saveProposal(it.proposal) }
            yes = 3
            val ranks = f.rankScan(offers) { true }
            assertEquals(RankReason.SELECTED, ranks.getValue("LINKUSDT").reason)
            assertEquals(ProposalStatus.PENDING, store.proposal("rank-LINKUSDT")!!.status)
            assertEquals(ProposalStatus.SKIPPED, store.proposal("rank-OTHERUSDT")!!.status)
            assertEquals(2, submissions)
            f.rankScan(offers) { true }
            assertEquals(2, submissions)
        }
}
