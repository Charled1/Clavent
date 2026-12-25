package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AccountSyncTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()
    private val contextId =
        runBlocking {
            BinanceFutures(FakeFuturesHttp(), { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now }).contextId()
        }

    private fun http(
        positionsJson: String,
        openOrdersJson: String = "[]",
        algoOrdersJson: String = "[]",
        margin: Double = 6.76,
        incomeJson: String = "[]",
        commissionJson: String = "[]",
    ): FakeFuturesHttp =
        FakeFuturesHttp().apply {
            respond = { request ->
                when {
                    request.url.contains("/fapi/v2/account") ->
                        HttpResponse(
                            200,
                            """
                            {
                              "totalMarginBalance":"$margin","totalWalletBalance":"6.5",
                              "availableBalance":"5","totalUnrealizedProfit":"0.26"
                            }
                            """.trimIndent(),
                        )
                    request.url.contains("/fapi/v3/positionRisk") -> HttpResponse(200, positionsJson)
                    request.url.contains("/fapi/v1/positionSide/dual") -> HttpResponse(200, """{"dualSidePosition":false}""")
                    request.url.contains("/fapi/v1/openOrders") -> HttpResponse(200, openOrdersJson)
                    request.url.contains("/fapi/v1/openAlgoOrders") -> HttpResponse(200, algoOrdersJson)
                    request.url.contains("/fapi/v1/income") ->
                        HttpResponse(200, if (request.url.contains("incomeType=COMMISSION")) commissionJson else incomeJson)
                    else -> error("unexpected request ${request.url}")
                }
            }
        }

    private fun client(http: Http): BinanceFutures {
        return BinanceFutures(http, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
    }

    private fun closed(
        id: String,
        pnl: Double,
        closedAt: Long,
    ) = Position(
        id,
        Kind.REAL,
        null,
        "BTCUSDT",
        Side.LONG,
        100.0,
        1.0,
        95.0,
        110.0,
        closedAt - 60_000,
        closedAt - 1_000,
        closedAt = closedAt,
        exit = 100.0 + pnl,
        exitReason = ExitReason.MANUAL,
        pnl = pnl,
        r = pnl / 5.0,
        initialRisk = 5.0,
        contextId = contextId,
    )

    @Test fun `sync keeps both observed extremes across price updates`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "live", Kind.REAL, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, now - 60000, now - 1000,
                    contextId = contextId, initialRisk = 5.0, originalQty = 1.0,
                ),
            )
            for (mark in listOf(97, 108, 100)) {
                val rows = """[{"symbol":"BTCUSDT","positionAmt":"1","entryPrice":"100","unRealizedProfit":"0","markPrice":"$mark"}]"""
                AccountSync(client(http(rows)), store) { now }.sync()
            }
            assertEquals(Excursion(0.6, 1.6), store.positions(Kind.REAL, true).single().excursion)
        }

    @Test fun `unbound legacy positions are not claimed by current account`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position("legacy", Kind.REAL, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, now - 60_000, now - 1_000),
            )
            AccountSync(client(http("[]")), store) { now }.sync()
            assertTrue(store.positions(Kind.REAL, true).single().id == "legacy")
            assertTrue(store.journal(10).none { it.positionId == "legacy" })
        }

    @Test fun `syncAdoptsExchangePositionOnce`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val http =
                http(
                    """
                    [{
                      "symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100",
                      "unRealizedProfit":"1","leverage":"5","marginType":"cross","positionSide":"BOTH"
                    }]
                    """.trimIndent(),
                )
            val sync = AccountSync(client(http), store) { now }
            sync.sync()
            sync.sync()
            assertEquals(1, store.positions(Kind.REAL, true).size)
            assertEquals(null, store.positions(Kind.REAL, true).single().pnl)
            assertEquals(1.0, store.positions(Kind.REAL, true).single().unrealizedPnl!!, 1e-9)
            assertEquals(1, store.journal(10).count { it.event == JournalEvent.ENTRY })
        }

    @Test fun `a waiting limit entry holds the slot and its fill is not adopted as a foreign position`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveProposal(
                Proposal(
                    "p", Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 96.0, "s", "r", emptyList(), emptyMap(), emptyList(), now, now,
                    GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.PENDING, contextId, pendingUntil = now + 1,
                ),
            )
            val waiting = AccountSync(client(http("[]")), store) { now }.sync()
            assertEquals(1, waiting.openPositions)
            assertEquals(1, waiting.tradesToday)
            assertEquals(setOf("BTCUSDT"), waiting.symbolsTradedToday)
            val filled = """[{"symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100","unRealizedProfit":"1","positionSide":"BOTH"}]"""
            val state = AccountSync(client(http(filled)), store) { now }.sync()
            assertEquals(1, state.openPositions)
            assertTrue(store.positions(Kind.REAL).isEmpty())
        }

    @Test fun `open positions and waiting entries report their symbols risk and margin`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveProposal(
                waitingProposal("w", createdAt = now, pendingUntil = now + 1).copy(
                    symbol = "ETHUSDT",
                    gate = GateResult(true, emptyList(), emptyList(), emptyList(), Sizing(1.0, 50.0, 10.0, 2.5, 6.0, 0.05, 2.0)),
                ),
            )
            val held =
                """[{"symbol":"BTCUSDT","positionAmt":"2","entryPrice":"100","unRealizedProfit":"4","positionSide":"BOTH",
                    "markPrice":"102","initialMargin":"40"}]"""
            val stop =
                """[{"algoId":1,"orderType":"STOP_MARKET","symbol":"BTCUSDT","side":"SELL","triggerPrice":"95",
                    "closePosition":true,"reduceOnly":false,"algoStatus":"NEW"}]"""
            val state = AccountSync(client(http(held, algoOrdersJson = stop)), store) { now }.sync()
            assertEquals(setOf("BTCUSDT", "ETHUSDT"), state.openSymbols)
            assertEquals("7 a coin from the current price to the stop with the cost of closing there, and the waiting trade's own risk", 16.69, state.openRisk, 1e-9)
            assertEquals(50.0, state.usedMargin, 1e-9)
        }

    private fun waitingProposal(
        id: String,
        createdAt: Long,
        pendingUntil: Long?,
    ) = Proposal(
        id, Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 96.0, "s", "r", emptyList(), emptyMap(), emptyList(),
        createdAt, createdAt, GateResult(true, emptyList(), emptyList(), emptyList(), null),
        ProposalStatus.PENDING, contextId, pendingUntil = pendingUntil,
    )

    /** G1/D6: a waiting entry whose GTD already passed holds no slot and counts no daily trade. */
    @Test fun `expired waiting entry counts nowhere`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveProposal(waitingProposal("stale", createdAt = now - 24 * 3_600_000, pendingUntil = now - 3_600_000))
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertEquals(0, state.openPositions)
            assertEquals(0, state.tradesToday)
            assertTrue(state.symbolsTradedToday.isEmpty())
        }

    /** G1/D6: a still-live waiting entry from yesterday holds its slot but is not today's trade. */
    @Test fun `live waiting entry from yesterday holds the slot but not todays trade`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveProposal(waitingProposal("overnight", createdAt = now - 24 * 3_600_000, pendingUntil = now + 3_600_000))
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertEquals(1, state.openPositions)
            assertEquals(0, state.tradesToday)
            assertTrue(state.symbolsTradedToday.isEmpty())
        }

    @Test fun `stopless exchange position is counted`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val http =
                http(
                    """
                    [{
                      "symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100",
                      "unRealizedProfit":"1","leverage":"5","marginType":"cross","positionSide":"BOTH"
                    }]
                    """.trimIndent(),
                )
            val state = AccountSync(client(http), store) { now }.sync()
            assertEquals(1, state.stoplessPositions)
        }

    @Test fun `sync selects the most protective fixed stop`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100",
                  "unRealizedProfit":"1","positionSide":"BOTH"
                }]
                """.trimIndent()
            val orders =
                """
                [
                  {"orderId":1,"symbol":"BTCUSDT","side":"SELL","type":"STOP_MARKET","stopPrice":"95","closePosition":true,"status":"NEW"},
                  {"orderId":2,"symbol":"BTCUSDT","side":"SELL","type":"STOP_MARKET","stopPrice":"96","closePosition":true,"status":"NEW"}
                ]
                """.trimIndent()
            AccountSync(client(http(open, openOrdersJson = orders)), store) { now }.sync()
            val position = store.positions(Kind.REAL, true).single()
            assertEquals(96.0, position.stop, 1e-9)
            assertTrue(position.stopKnown)
        }

    @Test fun `algo stop is reconciled from the algo service`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val http =
                http(
                    """
                    [{
                      "symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100",
                      "unRealizedProfit":"1","positionSide":"BOTH"
                    }]
                    """.trimIndent(),
                    algoOrdersJson =
                        """
                        [{
                          "algoId":9,"orderType":"STOP_MARKET","symbol":"BTCUSDT","side":"SELL",
                          "triggerPrice":"95","closePosition":true,"reduceOnly":false,"algoStatus":"NEW"
                        }]
                        """.trimIndent(),
                )
            val state = AccountSync(client(http), store) { now }.sync()
            assertEquals(0, state.stoplessPositions)
            val position = store.positions(Kind.REAL, true).single()
            assertTrue(position.stopKnown)
            assertEquals(95.0, position.stop, 1e-9)
        }

    @Test fun `trades today counts real entries of the Istanbul day only`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val beforeMidnight = Instant.parse("2026-11-25T20:59:00Z").toEpochMilli()
            val afterMidnight = Instant.parse("2026-11-25T21:00:00Z").toEpochMilli()
            store.appendJournal(
                JournalLine("old", beforeMidnight, JournalEvent.ENTRY, Kind.REAL, symbol = "ETHUSDT", text = "old", contextId = contextId),
            )
            store.appendJournal(
                JournalLine(
                    "today",
                    afterMidnight,
                    JournalEvent.ENTRY,
                    Kind.REAL,
                    symbol = "BTCUSDT",
                    text = "today",
                    contextId = contextId,
                ),
            )
            store.appendJournal(JournalLine("paper", now, JournalEvent.ENTRY, Kind.PAPER, symbol = "SOLUSDT", text = "paper"))
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertEquals(1, state.tradesToday)
            assertEquals(setOf("BTCUSDT"), state.symbolsTradedToday)
        }

    @Test fun `two losses set a 24h pause`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val first = now - 60 * 60_000L
            val second = now - 30 * 60_000L
            store.savePosition(closed("loss-1", -2.0, first))
            store.savePosition(closed("loss-2", -2.0, second))
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertNotNull(state.pauseUntil)
            assertEquals(second + 24 * 60 * 60_000L, state.pauseUntil!!)
        }

    @Test fun `daily loss latch survives equity recovery`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.appendJournal(
                JournalLine("loss-limit", now, JournalEvent.LOSS_LIMIT, Kind.REAL, text = "daily loss limit", contextId = contextId),
            )
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertTrue(state.dailyLossBlocked)
        }

    @Test fun `account risk state ignores other contexts`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.appendJournal(
                JournalLine(
                    "current-day",
                    now - 60_000,
                    JournalEvent.DAY_START,
                    Kind.REAL,
                    text = "current",
                    equity = 100.0,
                    contextId = contextId,
                ),
            )
            store.appendJournal(
                JournalLine(
                    "other-day",
                    now - 60_000,
                    JournalEvent.DAY_START,
                    Kind.REAL,
                    text = "other",
                    equity = 1_000.0,
                    contextId = "other",
                ),
            )
            store.appendJournal(
                JournalLine("other-limit", now, JournalEvent.LOSS_LIMIT, Kind.REAL, text = "other limit", contextId = "other"),
            )
            store.appendJournal(
                JournalLine("other-entry", now, JournalEvent.ENTRY, Kind.REAL, symbol = "BTCUSDT", text = "other", contextId = "other"),
            )
            val state = AccountSync(client(http("[]", margin = 110.0)), store) { now }.sync()
            assertEquals(100.0, state.dayStartEquity!!, 1e-9)
            assertFalse(state.dailyLossBlocked)
            assertEquals(0, state.tradesToday)
        }

    @Test fun `missing baseline at half past midnight is not invented`() =
        runBlocking {
            val lateNow = Instant.parse("2026-11-26T21:30:00Z").toEpochMilli()
            val store = InMemoryFuturesStore()
            val client =
                BinanceFutures(
                    http("[]"),
                    { "https://testnet.binancefuture.com" },
                    { "key" to "secret" },
                    { lateNow },
                )
            val state = AccountSync(client, store) { lateNow }.sync()
            assertEquals(null, state.dayStartEquity)
            assertTrue(state.dailyLossBlocked)
            assertTrue(store.journal(10).none { it.event == JournalEvent.DAY_START })
        }

    @Test fun `midnight snapshot is captured only at the Istanbul boundary`() =
        runBlocking {
            val midnight = Instant.parse("2026-11-25T21:00:02Z").toEpochMilli()
            val store = InMemoryFuturesStore()
            val client =
                BinanceFutures(
                    http("[]"),
                    { "https://testnet.binancefuture.com" },
                    { "key" to "secret" },
                    { midnight },
                )
            assertTrue(AccountSync(client, store) { midnight }.captureDayStart())
            assertEquals(6.76, store.journal(10).single().equity!!, 1e-9)
        }

    @Test fun `late startup does not capture a fabricated midnight baseline`() =
        runBlocking {
            val lateNow = Instant.parse("2026-11-25T21:00:30Z").toEpochMilli()
            val store = InMemoryFuturesStore()
            val client =
                BinanceFutures(
                    http("[]"),
                    { "https://testnet.binancefuture.com" },
                    { "key" to "secret" },
                    { lateNow },
                )
            assertFalse(AccountSync(client, store) { lateNow }.captureDayStart())
            assertTrue(store.journal(10).none { it.event == JournalEvent.DAY_START })
        }

    @Test fun `user confirmed baseline provides an explicit recovery path`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            assertTrue(AccountSync(client(http("[]")), store) { now }.captureDayStart(userConfirmed = true))
            val baseline = store.journal(10).single()
            assertEquals(JournalEvent.DAY_START, baseline.event)
            assertEquals(6.76, baseline.equity!!, 1e-9)
            assertTrue(baseline.text.contains("User-confirmed"))
        }

    @Test fun `missing day baseline fails closed instead of inventing one`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertTrue(state.dailyLossBlocked)
            assertEquals(null, state.dayStartEquity)
        }

    @Test fun `approved attempts count toward daily limits`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.appendJournal(
                JournalLine("attempt", now, JournalEvent.ATTEMPT, Kind.REAL, symbol = "BTCUSDT", text = "attempt", contextId = contextId),
            )
            val state = AccountSync(client(http("[]")), store) { now }.sync()
            assertEquals(1, state.tradesToday)
            assertEquals(setOf("BTCUSDT"), state.symbolsTradedToday)
        }

    @Test fun `exchange close uses realized income rather than a fabricated zero`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(
                        closed("stale", -2.0, now - 1_000).copy(
                            closedAt = null,
                            exit = null,
                            exitReason = null,
                            pnl = null,
                            r = null,
                        ),
                    )
                }
            val income =
                """
                [{"symbol":"BTCUSDT","income":"-2.0","time":${now - 500},"tradeId":"1"}]
                """.trimIndent()
            AccountSync(client(http("[]", incomeJson = income)), store) { now }.sync()
            val closedRow = store.positions().single { it.id == "stale" }
            assertEquals(-2.0, closedRow.pnl!!, 1e-9)
            assertEquals(-0.4, closedRow.r!!, 1e-9)
        }

    @Test fun `reopened exchange position does not overwrite closed history`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"0.5","entryPrice":"100",
                  "unRealizedProfit":"1","leverage":"5","marginType":"cross","positionSide":"BOTH"
                }]
                """.trimIndent()
            AccountSync(client(http(open)), store) { now }.sync()
            val income =
                """[{"symbol":"BTCUSDT","income":"-2.0","time":$now,"tradeId":"1"}]"""
            AccountSync(client(http("[]", incomeJson = income)), store) { now }.sync()
            AccountSync(client(http(open)), store) { now }.sync()
            assertEquals(2, store.positions(Kind.REAL).size)
            assertEquals(1, store.positions(Kind.REAL).count { it.closedAt != null })
            assertEquals(1, store.positions(Kind.REAL, true).size)
        }

    @Test fun `ambiguous close and reopen between syncs fails closed`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "old",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    contextId = contextId,
                ),
            )
            val reopened =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"2.0","entryPrice":"110",
                  "unRealizedProfit":"0","positionSide":"BOTH"
                }]
                """.trimIndent()
            val income =
                """[{"symbol":"BTCUSDT","income":"-2.0","time":${now - 500},"tradeId":"1"}]"""
            AccountSync(client(http(reopened, incomeJson = income)), store) { now }.sync()
            assertEquals(1, store.positions(Kind.REAL).size)
            val unchanged = store.positions(Kind.REAL, true).single()
            assertEquals("old", unchanged.id)
            assertEquals(100.0, unchanged.entry, 1e-9)
            assertTrue(store.journal(10).any { it.text.contains("ambiguous", ignoreCase = true) })
        }

    @Test fun `external partial waits for realized pnl before changing quantity`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "external-partial",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    2.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    originalQty = 2.0,
                    initialRisk = 10.0,
                    contextId = contextId,
                ),
            )
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"1.5","entryPrice":"100",
                  "unRealizedProfit":"0","positionSide":"BOTH"
                }]
                """.trimIndent()
            val commission =
                """[{"symbol":"BTCUSDT","income":"-0.1","time":${now - 500},"tranId":2,"incomeType":"COMMISSION"}]"""
            AccountSync(client(http(open, commissionJson = commission)), store) { now }.sync()
            assertEquals(2.0, store.positions(Kind.REAL, true).single().qty, 1e-9)
            val income =
                """[{"symbol":"BTCUSDT","income":"0.4","time":$now,"tradeId":"1","incomeType":"REALIZED_PNL"}]"""
            AccountSync(client(http(open, incomeJson = income, commissionJson = commission)), store) { now }.sync()
            val position = store.positions(Kind.REAL, true).single()
            assertEquals(1.5, position.qty, 1e-9)
            assertEquals(0.3, position.realizedPnl, 1e-9)
        }

    @Test fun `stale close waits for realized pnl evidence`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "stale-pending",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    initialRisk = 5.0,
                    contextId = contextId,
                ),
            )
            val commission =
                """[{"symbol":"BTCUSDT","income":"-0.1","time":${now - 500},"tranId":2,"incomeType":"COMMISSION"}]"""
            AccountSync(client(http("[]", commissionJson = commission)), store) { now }.sync()
            assertTrue(store.positions(Kind.REAL, true).isNotEmpty())
            val income =
                """[{"symbol":"BTCUSDT","income":"-2.0","time":$now,"tradeId":"1","incomeType":"REALIZED_PNL"}]"""
            AccountSync(client(http("[]", incomeJson = income, commissionJson = commission)), store) { now }.sync()
            val closed = store.positions(Kind.REAL).single { it.closedAt != null }
            assertEquals(-2.1, closed.pnl!!, 1e-9)
        }

    @Test fun `commission first does not acknowledge a local close before realized pnl`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "commission-first",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    contextId = contextId,
                    localCloseVersion = 1,
                ),
            )
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"1.0","entryPrice":"100",
                  "unRealizedProfit":"0","positionSide":"BOTH"
                }]
                """.trimIndent()
            val commission =
                """[{"symbol":"BTCUSDT","income":"-0.1","time":${now - 500},"tranId":2,"incomeType":"COMMISSION"}]"""
            AccountSync(client(http(open, commissionJson = commission)), store) { now }.sync()
            assertEquals(0, store.positions(Kind.REAL, true).single().incomeSyncedLocalCloseVersion)
            val income =
                """[{"symbol":"BTCUSDT","income":"0.35","time":$now,"tradeId":"1","incomeType":"REALIZED_PNL"}]"""
            AccountSync(client(http(open, incomeJson = income, commissionJson = commission)), store) { now }.sync()
            val position = store.positions(Kind.REAL, true).single()
            assertEquals(1, position.incomeSyncedLocalCloseVersion)
            assertEquals(0.25, position.realizedPnl, 1e-9)
            assertTrue(store.journal(10).none { it.text.contains("ambiguous", ignoreCase = true) })
        }

    @Test fun `delayed income acknowledges pending local closes only when observed`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "delayed-partials",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    originalQty = 2.0,
                    contextId = contextId,
                    localCloseVersion = 2,
                ),
            )
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"1.0","entryPrice":"100",
                  "unRealizedProfit":"0","positionSide":"BOTH"
                }]
                """.trimIndent()
            AccountSync(client(http(open)), store) { now }.sync()
            assertEquals(0, store.positions(Kind.REAL, true).single().incomeSyncedLocalCloseVersion)
            val income =
                """
                [
                  {"symbol":"BTCUSDT","income":"0.35","time":${now - 500},"tradeId":"1"},
                  {"symbol":"BTCUSDT","income":"0.65","time":$now,"tradeId":"2"}
                ]
                """.trimIndent()
            AccountSync(client(http(open, incomeJson = income)), store) { now }.sync()
            val position = store.positions(Kind.REAL, true).single()
            assertEquals(2, position.incomeSyncedLocalCloseVersion)
            assertEquals(1.0, position.realizedPnl, 1e-9)
            assertTrue(store.journal(10).none { it.text.contains("ambiguous", ignoreCase = true) })
        }

    @Test fun `locally applied partial close does not freeze later syncs`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                Position(
                    "local-partial",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.41,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    originalQty = 2.0,
                    realizedPnl = 0.35,
                    contextId = contextId,
                    localCloseVersion = 1,
                ),
            )
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"1.41","entryPrice":"100",
                  "unRealizedProfit":"0","positionSide":"BOTH"
                }]
                """.trimIndent()
            val income =
                """[{"symbol":"BTCUSDT","income":"0.35","time":${now - 500},"tradeId":"1"}]"""
            AccountSync(client(http(open, incomeJson = income)), store) { now }.sync()
            val position = store.positions(Kind.REAL, true).single()
            assertEquals(0.35, position.realizedPnl, 1e-9)
            assertEquals(1, position.incomeSyncedLocalCloseVersion)
            assertTrue(store.journal(10).none { it.text.contains("ambiguous", ignoreCase = true) })
        }

    @Test fun `partial exchange income is reconciled without double counting`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val open =
                """
                [{
                  "symbol":"BTCUSDT","positionAmt":"1.0","entryPrice":"100",
                  "unRealizedProfit":"0","leverage":"5","marginType":"cross","positionSide":"BOTH"
                }]
                """.trimIndent()
            store.savePosition(
                Position(
                    "real-partial",
                    Kind.REAL,
                    null,
                    "BTCUSDT",
                    Side.LONG,
                    100.0,
                    1.0,
                    95.0,
                    110.0,
                    now - 60_000,
                    now - 1_000,
                    originalQty = 2.0,
                    realizedPnl = 0.35,
                    contextId = contextId,
                ),
            )
            AccountSync(client(http(open)), store) { now }.sync()
            assertEquals(0.35, store.positions(Kind.REAL, true).single().realizedPnl, 1e-9)
            val income =
                """
                [
                  {"symbol":"BTCUSDT","income":"0.35","time":${now - 500},"tradeId":"1"},
                  {"symbol":"BTCUSDT","income":"0.65","time":$now,"tradeId":"2"}
                ]
                """.trimIndent()
            AccountSync(client(http("[]", incomeJson = income)), store) { now }.sync()
            val closed = store.positions(Kind.REAL).single { it.closedAt != null }
            assertEquals(1.0, closed.pnl!!, 1e-9)
            assertEquals(1.0, closed.realizedPnl, 1e-9)
        }

    @Test fun `sync uses configured loss and pause thresholds`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.appendJournal(
                JournalLine(
                    "day-start",
                    now - 60_000,
                    JournalEvent.DAY_START,
                    Kind.REAL,
                    text = "day start",
                    equity = 100.0,
                    contextId = contextId,
                ),
            )
            val first = now - 60 * 60_000L
            val second = now - 30 * 60_000L
            store.savePosition(closed("loss-1", -2.0, first))
            store.savePosition(closed("loss-2", -2.0, second))
            val configured = RuleSet(h4DailyLossPct = 4.0, r5Losses = 2, r5PauseHours = 12)
            val state = AccountSync(client(http("[]", margin = 95.0)), store, { configured }) { now }.sync()
            assertTrue(state.dailyLossBlocked)
            assertEquals(second + 12 * 60 * 60_000L, state.pauseUntil!!)
        }

    @Test fun `exchange close includes commission and uses the final income timestamp`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.savePosition(
                closed("stale-net", -2.0, now - 1_000).copy(
                    closedAt = null,
                    exit = null,
                    exitReason = null,
                    pnl = null,
                    r = null,
                ),
            )
            val income =
                """[{"symbol":"BTCUSDT","income":"-2.0","time":${now - 500},"tradeId":"1","incomeType":"REALIZED_PNL"}]"""
            val commission =
                """[{"symbol":"BTCUSDT","income":"-0.1","time":${now - 200},"tranId":2,"incomeType":"COMMISSION"}]"""
            AccountSync(client(http("[]", incomeJson = income, commissionJson = commission)), store) { now }.sync()
            val closedRow = store.positions().single { it.id == "stale-net" }
            assertEquals(-2.1, closedRow.pnl!!, 1e-9)
            assertEquals(now - 200, closedRow.closedAt!!)
        }

    @Test fun `day start equity is kept for the Istanbul day`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.appendJournal(
                JournalLine(
                    "day-start",
                    now - 60 * 60_000L,
                    JournalEvent.DAY_START,
                    Kind.REAL,
                    text = "day start",
                    equity = 6.76,
                    contextId = contextId,
                ),
            )
            val sync = AccountSync(client(http("[]", margin = 6.76)), store) { now }
            assertEquals(6.76, sync.sync().dayStartEquity!!, 1e-9)
            val next = AccountSync(client(http("[]", margin = 5.0)), store) { now }
            assertEquals(6.76, next.sync().dayStartEquity!!, 1e-9)
            assertTrue(store.journal(10).any { it.event == JournalEvent.DAY_START && it.equity == 6.76 })
        }
}
