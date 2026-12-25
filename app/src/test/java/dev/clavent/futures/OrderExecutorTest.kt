package dev.clavent.futures

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.math.abs

class OrderExecutorTest {
    private val now = 1_700_000_000_000L
    private val contextId =
        runBlocking {
            BinanceFutures(FakeFuturesHttp(), { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now }).contextId()
        }
    private val rules = RuleSet(leverage = 10, r8bMinRr = 2.4)
    private val fresh = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
    private val market =
        GateInputData(
            entry = 10.36,
            executionMark = ExecutionMark("LINKUSDT", 10.36, now),
            atr1h = 0.115,
            atr3d = null,
            wick = 10.447,
            trend4h = Trend.DOWN,
            btc24hPct = 1.0,
            qtyStep = 0.01,
        )

    private fun proposal(
        id: String = "p1",
        expiresAt: Long = now + 15 * 60_000L,
        status: ProposalStatus = ProposalStatus.OPEN,
    ): Proposal {
        val input =
            GateInput(
                "LINKUSDT",
                Side.SHORT,
                10.36,
                10.50,
                9.95,
                10.40,
                Trend.DOWN,
                0.115,
                null,
                10.447,
                1.0,
                0.01,
            )
        return Proposal(
            id = id,
            source = Source.CHAT,
            symbol = "LINKUSDT",
            side = Side.SHORT,
            entry = 10.36,
            stop = 10.50,
            tp = 9.95,
            invalidation = 10.40,
            setup = "trend devamı",
            reasoning = "test",
            drawings = emptyList(),
            indicators = emptyMap(),
            lessonsUsed = emptyList(),
            createdAt = now - 1_000,
            expiresAt = expiresAt,
            gate = OrderGate.check(input, fresh, rules, now = now),
            status = status,
            contextId = contextId,
        )
    }

    private fun position(
        id: String = "real-1",
        stop: Double = 10.50,
        qty: Double = 2.41,
    ) = Position(
        id = id,
        kind = Kind.REAL,
        proposalId = "p1",
        symbol = "LINKUSDT",
        side = Side.SHORT,
        entry = 10.36,
        qty = qty,
        stop = stop,
        tp = 9.95,
        openedAt = now - 10_000,
        lastCandleTime = now - 1_000,
        initialRisk = qty * abs(10.36 - stop),
        contextId = contextId,
    )

    private fun proposalTap(): ConfirmedTap = ConfirmedTap.fromBiometric("p1", now, ActionBinding.proposal(proposal()))

    private fun closeTap(positionId: String = "real-1"): ConfirmedTap = ConfirmedTap.fromBiometric(positionId, now, ActionBinding.close(positionId))

    private fun stopTap(
        positionId: String = "real-1",
        newStop: Double,
    ): ConfirmedTap = ConfirmedTap.fromBiometric("advice", now, ActionBinding.stop("advice", positionId, newStop))

    private fun partialTap(
        positionId: String = "real-1",
        fraction: Double,
    ): ConfirmedTap = ConfirmedTap.fromBiometric("advice", now, ActionBinding.partial("advice", positionId, fraction))

    private fun http(
        fillPrice: Double = 10.36,
        fillQty: Double = 2.41,
        stopCode: Int = 200,
        dual: Boolean = false,
        positionsJson: String =
            """
            [{
              "symbol":"LINKUSDT","positionAmt":"-2.41","entryPrice":"10.36","unRealizedProfit":"0",
              "positionSide":"BOTH"
            }]
            """.trimIndent(),
        openOrdersJson: String = "[]",
        algoOrdersJson: String =
            """
            [{
              "algoId":301,"orderType":"STOP_MARKET","symbol":"LINKUSDT","side":"BUY",
              "triggerPrice":"10.20","closePosition":true,"reduceOnly":false,"algoStatus":"NEW"
            }]
            """.trimIndent(),
        closePrice: Double = 10.0,
        withdrawEnabled: Boolean = false,
        leverage: Int = 10,
        marginType: String = "CROSSED",
        closeFailures: Int = 0,
        fillStatus: String = "FILLED",
        cancelFailures: Set<Long> = emptySet(),
        lostEntryResponse: Boolean = false,
        leverageCode: Int = 200,
        entryRejectCode: Int = 0,
        mark: () -> String = { "10.36" },
        stopFailures: Int = 0,
        order: () -> Pair<Double, String> = { fillQty to fillStatus },
        onDelete: () -> Unit = {},
        /** The position is gone once a reducing order went through, as on the exchange. */
        flatAfterClose: Boolean = false,
    ): FakeFuturesHttp =
        FakeFuturesHttp().apply {
            var flat = false
            var closeAttempts = 0
            var stopAttempts = 0
            var symbolLeverage = leverage
            var symbolMargin = marginType
            var entryAttempted = false
            respond = { request ->
                when {
                    request.url.contains("api.binance.com/sapi/v1/account/apiRestrictions") ->
                        HttpResponse(200, """{"enableWithdrawals":$withdrawEnabled,"enableFutures":true}""")
                    request.url.contains("/fapi/v1/positionSide/dual") ->
                        HttpResponse(200, """{"dualSidePosition":$dual}""")
                    request.url.contains("/fapi/v3/positionRisk") -> HttpResponse(200, if (flat) "[]" else positionsJson)
                    request.url.contains("/fapi/v2/account") ->
                        HttpResponse(
                            200,
                            """
                            {"totalMarginBalance":"6.76","totalWalletBalance":"6.5",
                             "availableBalance":"5","totalUnrealizedProfit":"0"}
                            """.trimIndent(),
                        )
                    request.url.contains("/fapi/v1/income") -> HttpResponse(200, "[]")
                    request.url.contains("/fapi/v1/openOrders") -> HttpResponse(200, openOrdersJson)
                    request.url.contains("/fapi/v1/openAlgoOrders") -> HttpResponse(200, algoOrdersJson)
                    request.url.contains("/fapi/v1/symbolConfig") ->
                        HttpResponse(200, """[{"symbol":"LINKUSDT","marginType":"$symbolMargin","leverage":$symbolLeverage}]""")
                    request.method == "POST" && request.url.contains("/fapi/v1/leverage") ->
                        if (leverageCode != 200) {
                            HttpResponse(leverageCode, """{"code":-4028,"msg":"Leverage is not valid"}""")
                        } else {
                            symbolLeverage = param(request, "leverage")!!.toInt()
                            HttpResponse(200, """{"symbol":"LINKUSDT","leverage":$symbolLeverage,"maxNotionalValue":"1000000"}""")
                        }
                    request.method == "POST" && request.url.contains("/fapi/v1/marginType") -> {
                        symbolMargin = param(request, "marginType")!!
                        HttpResponse(200, """{"code":200,"msg":"success"}""")
                    }
                    request.url.contains("/fapi/v1/exchangeInfo") ->
                        HttpResponse(
                            200,
                            """
                            {"symbols":[{"symbol":"LINKUSDT","status":"TRADING","filters":[
                              {"filterType":"LOT_SIZE","stepSize":"0.01"},
                              {"filterType":"PRICE_FILTER","tickSize":"0.01"},
                              {"filterType":"MIN_NOTIONAL","notional":"5"}
                            ]}]}
                            """.trimIndent(),
                        )
                    request.url.contains("/fapi/v1/premiumIndex") -> HttpResponse(200, """{"markPrice":"${mark()}"}""")
                    request.method == "DELETE" -> {
                        onDelete()
                        if (param(request, "orderId")?.toLongOrNull() in cancelFailures) {
                            HttpResponse(503, """{"code":503,"msg":"cancel failed"}""")
                        } else {
                            HttpResponse(200, """{"orderId":201,"status":"CANCELED"}""")
                        }
                    }
                    request.method == "GET" && request.url.contains("/fapi/v1/order") && request.url.contains("origClientOrderId") ->
                        order().let { (orderQty, orderStatus) ->
                            HttpResponse(
                                200,
                                """
                                {
                                  "orderId":123,"symbol":"LINKUSDT","side":"SELL","executedQty":"$orderQty",
                                  "avgPrice":"$fillPrice","status":"$orderStatus"
                                }
                                """.trimIndent(),
                            )
                        }
                    request.method == "POST" && request.url.contains("/fapi/v1/algoOrder") -> {
                        val type = param(request, "type")
                        if (type == "STOP_MARKET" && ++stopAttempts <= stopFailures) {
                            throw IOException("stop response lost")
                        } else if (type == "STOP_MARKET" && stopCode != 200) {
                            HttpResponse(stopCode, """{"code":-2019,"msg":"stop rejected"}""")
                        } else {
                            HttpResponse(
                                200,
                                """{"algoId":${if (type == "STOP_MARKET") 201 else 202},"algoStatus":"NEW"}""",
                            )
                        }
                    }
                    request.method == "POST" && request.url.contains("/fapi/v1/order") -> {
                        val type = param(request, "type")
                        when (type) {
                            "STOP_MARKET" ->
                                if (stopCode == 200) {
                                    HttpResponse(200, """{"orderId":201,"status":"NEW"}""")
                                } else {
                                    HttpResponse(stopCode, """{"code":-2019,"msg":"stop rejected"}""")
                                }
                            "TAKE_PROFIT_MARKET" -> HttpResponse(200, """{"orderId":202,"status":"NEW"}""")
                            "LIMIT" ->
                                when {
                                    entryRejectCode != 0 -> HttpResponse(400, """{"code":$entryRejectCode,"msg":"refused"}""")
                                    lostEntryResponse && !entryAttempted -> {
                                        entryAttempted = true
                                        throw IOException("entry response lost")
                                    }
                                    else -> HttpResponse(200, """{"orderId":123,"status":"NEW"}""")
                                }
                            "MARKET" -> {
                                val reduceOnly = param(request, "reduceOnly") == "true"
                                if (reduceOnly) closeAttempts += 1
                                if (reduceOnly && closeAttempts <= closeFailures) {
                                    HttpResponse(503, """{"code":503,"msg":"temporary close failure"}""")
                                } else {
                                    if (reduceOnly && flatAfterClose) flat = true
                                    HttpResponse(
                                        200,
                                        """
                                        {
                                          "orderId":${if (reduceOnly) 124 else 123},"symbol":"LINKUSDT","side":"SELL",
                                          "executedQty":"$fillQty","avgPrice":"${if (reduceOnly) closePrice else fillPrice}",
                                          "status":"$fillStatus"
                                        }
                                        """.trimIndent(),
                                    )
                                }
                            }
                            else -> error("unexpected order type $type")
                        }
                    }
                    else -> error("unexpected request ${request.method} ${request.url}")
                }
            }
        }

    private var later = 0L

    private suspend fun executor(
        http: FakeFuturesHttp,
        store: FuturesStore = InMemoryFuturesStore(),
        account: () -> AccountState = { fresh },
        market: suspend () -> GateInputData = { this.market },
        rules: () -> RuleSet = { this.rules },
        audit: (String) -> Unit = {},
        notify: (OrderEvent) -> Unit = {},
        baseUrl: String = "https://testnet.binancefuture.com",
        latchEmergency: () -> Unit = {},
    ): OrderExecutor {
        val client = BinanceFutures(http, { baseUrl }, { "key" to "secret" }, { now })
        return OrderExecutor(client, store, rules, { _ -> account() }, { market() }, audit, notify, latchEmergency) { now + later }
    }

    @Test fun `proposal from another account context is blocked`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    saveProposal(proposal().copy(contextId = "other-context"))
                }
            val http = http()
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `position from another account context cannot be closed`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(position().copy(contextId = "other-context"))
                }
            val http = http()
            val result = executor(http, store).closePosition(closeTap(), "real-1")
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `biometric action must match the proposal`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val wrongTap = ConfirmedTap.fromBiometric("p1", now, "proposal:other")
            val result = executor(http, store).execute(wrongTap)
            assertTrue(result is ExecResult.Failed)
            assertTrue(http.requests.isEmpty())
        }

    @Test fun `a queued second approval of a proposal the first one blocked shows the blocking rule`() =
        runBlocking {
            // Two taps on Approve gave two prompts; the first attempt blocked the proposal and replaced its gate.
            val blockedGate = GateResult(false, listOf(Finding("R5", "max open positions")), emptyList(), emptyList(), null)
            val store = InMemoryFuturesStore().apply { saveProposal(proposal().copy(gate = blockedGate, status = ProposalStatus.BLOCKED)) }
            val http = http()
            val result = executor(http, store).execute(proposalTap())
            assertTrue("was $result", result is ExecResult.Blocked)
            assertEquals("R5", (result as ExecResult.Blocked).gate.blocks.single().rule)
            assertTrue(http.requests.none { it.method == "POST" })
        }

    @Test fun `a failed attempt keeps its reason on the proposal`() =
        runBlocking {
            // A later tap or reload must still be able to say why it failed.
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(stopCode = 400, algoOrdersJson = "[]", flatAfterClose = true)
            val result = executor(http, store).execute(proposalTap())
            assertTrue("was $result", result is ExecResult.Failed)
            val saved = store.proposal("p1")!!
            assertEquals(ProposalStatus.FAILED, saved.status)
            assertEquals((result as ExecResult.Failed).reason, saved.failure)
        }

    private fun entry(http: FakeFuturesHttp) = http.requests.firstOrNull { it.method == "POST" && it.url.contains("/fapi/v1/order") && http.param(it, "type") == "LIMIT" }

    private suspend fun approveAt(
        price: Double,
        rules: RuleSet = this.rules,
    ): Triple<ExecResult, FakeFuturesHttp, FuturesStore> {
        val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
        val http = http()
        val result = executor(http, store, market = { market.copy(entry = price, executionMark = ExecutionMark("LINKUSDT", price, now)) }, rules = { rules }).execute(proposalTap())
        return Triple(result, http, store)
    }

    @Test fun `the entry is a limit order at the card's price that the exchange drops after four hours`() =
        runBlocking {
            // 10.30 was the market entry that failed R/R; the limit still waits at 10.36.
            val (result, http, _) = approveAt(10.30)
            assertTrue("was $result", result is ExecResult.Done)
            val entry = entry(http)!!
            assertEquals("10.36", http.param(entry, "price"))
            assertEquals("2.41", http.param(entry, "quantity"))
            assertEquals("GTD", http.param(entry, "timeInForce"))
            assertEquals(((now + 4 * 3_600_000L) / 1000 * 1000).toString(), http.param(entry, "goodTillDate"))
            assertTrue(http.requests.none { it.method == "POST" && http.param(it, "type") == "MARKET" })
        }

    @Test fun expiredDuringMarketRefreshNeverSubmits() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val result =
                executor(http, store, market = {
                    later = 15 * 60_000L
                    market
                }).execute(proposalTap())
            assertEquals(ExecResult.Expired, result)
            assertEquals(ProposalStatus.EXPIRED, store.proposal("p1")?.status)
            assertNull(entry(http))
        }

    @Test fun invalidExecutionMarksNeverSubmit() =
        runBlocking {
            val valid = ExecutionMark("LINKUSDT", 10.36, now)
            for (bad in listOf(
                null,
                valid.copy(symbol = "BTCUSDT"),
                valid.copy(at = now - 15_001),
                valid.copy(at = now + 2_001),
                valid.copy(price = Double.NaN),
                valid.copy(price = 0.0),
                valid.copy(price = 10.37),
            )) {
                val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
                val http = http()
                val result = executor(http, store, market = { market.copy(executionMark = bad) }).execute(proposalTap())
                assertTrue(result is ExecResult.Failed)
                assertNull(entry(http))
            }
        }

    @Test fun `a price past the stop or the target sends nothing`() =
        runBlocking {
            for (price in listOf(10.51, 9.94)) {
                val (result, http, _) = approveAt(price)
                assertEquals("price_passed", (result as ExecResult.Blocked).gate.blocks.single().code)
                assertNull(entry(http))
            }
        }

    @Test fun `an unfilled limit waits without a position and the stop and target come with the fill`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 0.0 to "NEW"
            val events = mutableListOf<OrderEvent>()
            val http = http(order = { order })
            val executor = executor(http, store, notify = { events += it })
            assertTrue(executor.execute(proposalTap()) is ExecResult.Waiting)
            assertEquals(ProposalStatus.PENDING, store.proposal("p1")!!.status)
            assertTrue(store.positions(Kind.REAL, true).isEmpty())
            assertEquals(listOf("LIMIT"), http.requests.filter { it.method == "POST" }.map { http.param(it, "type") })
            executor.checkPending()
            assertEquals(ProposalStatus.PENDING, store.proposal("p1")!!.status)
            order = 2.41 to "FILLED"
            executor.checkPending()
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
            assertEquals(
                listOf("LIMIT", "STOP_MARKET", "TAKE_PROFIT_MARKET"),
                http.requests.filter { it.method == "POST" }.map { http.param(it, "type") },
            )
            assertEquals("p1", store.positions(Kind.REAL, true).single().proposalId)
            assertTrue(events.any { it is OrderEvent.OrderPlaced })
            executor.checkPending()
            assertEquals(1, store.positions(Kind.REAL).size)
        }

    @Test fun `a partial fill drops the rest of the order and protects what filled`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 1.0 to "PARTIALLY_FILLED"
            val http = http(order = { order }, onDelete = { order = 1.2 to "CANCELED" })
            assertTrue(executor(http, store).execute(proposalTap()) is ExecResult.Done)
            assertEquals(1.2, store.positions(Kind.REAL, true).single().qty, 1e-9)
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
        }

    @Test fun `a partial fill whose rest could not be withdrawn is protected at once and the rest is withdrawn on the next look`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var reads = 0
            var withdrawn = 0
            val http =
                http(
                    order = {
                        reads += 1
                        if (reads == 2) throw IOException("offline")
                        1.0 to if (withdrawn > 1) "CANCELED" else "PARTIALLY_FILLED"
                    },
                    onDelete = { withdrawn += 1 },
                    algoOrdersJson = "[]",
                )
            val executor = executor(http, store)
            executor.execute(proposalTap())
            assertEquals(1, http.requests.count { it.method == "POST" && http.param(it, "type") == "STOP_MARKET" })
            assertEquals(ProposalStatus.PENDING, store.proposal("p1")!!.status)
            val withdrawals = http.requests.count { it.method == "DELETE" }
            executor.checkPending()
            assertTrue(http.requests.count { it.method == "DELETE" } > withdrawals)
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
        }

    @Test fun `a lost stop response is retried until the stop is on the exchange`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val events = mutableListOf<OrderEvent>()
            val http = http(stopFailures = 2, algoOrdersJson = "[]")
            val executor = executor(http, store, notify = { events += it })
            executor.execute(proposalTap())
            assertEquals(ProposalStatus.PENDING, store.proposal("p1")!!.status)
            assertTrue(events.any { it is OrderEvent.StopFailed })
            executor.checkPending()
            executor.checkPending()
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
            assertEquals(1, store.positions(Kind.REAL).size)
            assertTrue(store.positions(Kind.REAL, true).single().stopKnown)
            assertFalse(http.requests.any { it.method == "POST" && http.param(it, "reduceOnly") == "true" })
        }

    @Test fun `a stop already on the exchange is not placed twice on a retry`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(stopFailures = 1)
            val executor = executor(http, store)
            executor.execute(proposalTap())
            executor.checkPending()
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
            assertEquals(1, http.requests.count { it.method == "POST" && http.param(it, "type") == "STOP_MARKET" })
            assertEquals(1, http.requests.count { it.method == "POST" && http.param(it, "type") == "TAKE_PROFIT_MARKET" })
        }

    @Test fun `a target reached before the entry cancels the waiting order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 0.0 to "NEW"
            var mark = "10.30"
            val http = http(order = { order }, mark = { mark }, onDelete = { order = 0.0 to "CANCELED" })
            val executor = executor(http, store)
            executor.execute(proposalTap())
            mark = "9.94"
            executor.checkPending()
            assertEquals(ProposalStatus.EXPIRED, store.proposal("p1")!!.status)
            assertTrue(store.journal(50).none { it.event == JournalEvent.ENTRY || it.event == JournalEvent.ATTEMPT })
        }

    @Test fun `a fill that beats the cancel is protected`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 0.0 to "NEW"
            val http = http(order = { order }, onDelete = { order = 2.41 to "FILLED" })
            val executor = executor(http, store)
            executor.execute(proposalTap())
            assertTrue(executor.cancelPending("p1") is ExecResult.Done)
            assertEquals(1, http.requests.count { it.method == "POST" && http.param(it, "type") == "STOP_MARKET" })
        }

    @Test fun `the user can cancel a waiting order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 0.0 to "NEW"
            val http = http(order = { order }, onDelete = { order = 0.0 to "CANCELED" })
            val executor = executor(http, store)
            executor.execute(proposalTap())
            assertEquals(ExecResult.Cancelled, executor.cancelPending("p1"))
            assertEquals(ProposalStatus.EXPIRED, store.proposal("p1")!!.status)
        }

    @Test fun `the exchange dropping the order after four hours ends the wait`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            var order = 0.0 to "NEW"
            val http = http(order = { order }, onDelete = { order = 0.0 to "CANCELED" })
            val executor = executor(http, store)
            executor.execute(proposalTap())
            later = 4 * 3_600_000L - 1_000
            executor.checkPending()
            assertEquals(ProposalStatus.PENDING, store.proposal("p1")!!.status)
            later = 4 * 3_600_000L + 1_000
            executor.checkPending()
            assertEquals(ProposalStatus.EXPIRED, store.proposal("p1")!!.status)
        }

    @Test fun `a refused limit order fails with the reason`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val result = executor(http(entryRejectCode = -4016), store).execute(proposalTap())
            assertTrue((result as ExecResult.Failed).reason.contains("-4016"))
            assertEquals(ProposalStatus.FAILED, store.proposal("p1")!!.status)
        }

    @Test fun `a waiting order of another account is left alone`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    saveProposal(proposal(status = ProposalStatus.PENDING).copy(contextId = "other", pendingUntil = now + 1))
                }
            val http = http()
            executor(http, store).checkPending()
            assertTrue(http.requests.isEmpty())
        }

    /** G1/D6: a PENDING entry older than the newest hundred proposals must still settle. */
    @Test fun `an old pending entry beyond the last hundred proposals is still settled`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            store.saveProposal(
                proposal(id = "old-pending", status = ProposalStatus.PENDING)
                    .copy(createdAt = now - 10_000_000, pendingUntil = now + 3_600_000),
            )
            repeat(150) { i ->
                store.saveProposal(proposal(id = "newer-$i", status = ProposalStatus.APPROVED).copy(createdAt = now - 1_000 + i))
            }
            val http = http()
            val exec = executor(http, store)
            assertTrue("hasPending must see the old waiting entry", exec.hasPending())
            exec.checkPending()
            assertTrue("the old entry must be looked at", http.requests.isNotEmpty())
            assertEquals(ProposalStatus.APPROVED, store.proposal("old-pending")?.status)
        }

    @Test fun `a capped size below the minimum notional does not go out`() =
        runBlocking {
            val (result, http, _) = approveAt(10.36, RuleSet(leverage = 10, r8bMinRr = 2.4, h5MinNotional = 25.5))
            assertTrue("was $result", result is ExecResult.Blocked)
            assertNull(entry(http))
        }

    @Test fun `production shared context lock does not deadlock entry preflight`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            store.appendJournal(
                JournalLine(
                    "day-start",
                    now - 60_000,
                    JournalEvent.DAY_START,
                    Kind.REAL,
                    text = "day start",
                    equity = 6.76,
                    contextId = contextId,
                ),
            )
            val shared = Mutex()
            val http = http(positionsJson = "[]")
            val client = BinanceFutures(http, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now }, shared)
            val sync = AccountSync(client, store, { rules }) { now }
            val executor =
                OrderExecutor(
                    client,
                    store,
                    { rules },
                    { scoped -> sync.sync(scoped) },
                    { market },
                    {},
                    {},
                ) { now }
            val result = withTimeout(3_000) { executor.execute(proposalTap()) }
            assertTrue(result is ExecResult.Done)
        }

    @Test fun `execute re-runs the gate at tap time and sends nothing when it blocks`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val result = executor(http, store, market = { market.copy(btc24hPct = null) }).execute(proposalTap())
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `learned block rules are re-evaluated at tap time`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    saveProposal(proposal())
                    saveRule(LearnedRule("L1", "no shorts", Cond.SideIs(Side.SHORT), RuleMode.BLOCK, null, now, contextId))
                }
            val http = http()
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `withdraw enabled key cannot send a real order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(withdrawEnabled = true)
            val result =
                executor(http, store, baseUrl = "https://fapi.binance.com")
                    .execute(proposalTap())
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `partial close fill leaves the remainder open`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val result = executor(http(fillQty = 1.0), store).closePosition(closeTap(), "real-1")
            assertTrue(result is ExecResult.Done)
            result as ExecResult.Done
            assertEquals(null, result.position.closedAt)
            assertEquals(1.41, result.position.qty, 1e-9)
            assertTrue(result.position.realizedPnl != 0.0)
        }

    @Test fun `concurrent approval taps send one entry and keep the proposal approved`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val executor =
                executor(
                    http,
                    store,
                    market = {
                        yield()
                        this@OrderExecutorTest.market
                    },
                )
            val results =
                listOf(
                    async { executor.execute(proposalTap()) },
                    async { executor.execute(proposalTap()) },
                ).awaitAll()
            assertEquals(1, results.count { it is ExecResult.Done })
            assertEquals(1, http.requests.count { it.method == "POST" && http.param(it, "type") == "LIMIT" })
            assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
            assertEquals(1, store.positions(Kind.REAL, true).size)
        }

    @Test fun `partial close accumulates realized pnl and keeps original risk denominator`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val first = executor(http(fillQty = 1.0), store).partialClose(partialTap(fraction = 0.5), "real-1", 0.5, "advice")
            assertTrue(first is ExecResult.Done)
            val firstRealized = (first as ExecResult.Done).position.realizedPnl
            val remaining =
                """
                [{
                  "symbol":"LINKUSDT","positionAmt":"-1.41","entryPrice":"10.36","unRealizedProfit":"0",
                  "positionSide":"BOTH"
                }]
                """.trimIndent()
            val second = executor(http(fillQty = 1.41, positionsJson = remaining), store).closePosition(closeTap(), "real-1")
            assertTrue(second is ExecResult.Done)
            val closed = (second as ExecResult.Done).position
            val secondRealized = (10.36 - 10.0) * 1.41 - (10.36 + 10.0) * 1.41 * rules.feeRoundTrip / 2.0
            assertEquals(firstRealized + secondRealized, closed.realizedPnl, 1e-9)
            assertEquals(closed.realizedPnl, closed.pnl!!, 1e-9)
            assertEquals(closed.realizedPnl / (2.41 * 0.16), closed.r!!, 1e-9)
        }

    @Test fun `expired proposal is not sent`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal(expiresAt = now)) }
            val http = http()
            val result = executor(http, store).execute(proposalTap())
            assertEquals(ExecResult.Expired, result)
            assertTrue(http.requests.isEmpty())
        }

    @Test fun `lost entry response is reconciled by client order id and protected`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(lostEntryResponse = true)
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Done)
            assertTrue(http.requests.any { it.method == "GET" && it.url.contains("origClientOrderId") })
            val types = http.requests.filter { it.method == "POST" }.map { http.param(it, "type") }
            assertEquals(listOf("LIMIT", "STOP_MARKET", "TAKE_PROFIT_MARKET"), types)
            assertFalse(store.positions(Kind.REAL, true).single().reconciliationUnknown)
        }

    @Test fun `partial entry with failed stop cancels the remainder before closing`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(fillStatus = "PARTIALLY_FILLED", stopCode = 400, algoOrdersJson = "[]", flatAfterClose = true)
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Failed)
            assertTrue(http.requests.any { it.method == "DELETE" && http.param(it, "origClientOrderId") != null })
            assertTrue(store.positions(Kind.REAL, true).isEmpty())
        }

    @Test fun `entry fill places stop and tp close orders on the exchange`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Done)
            val types = http.requests.filter { it.method == "POST" }.map { http.param(it, "type") }
            assertEquals(listOf("LIMIT", "STOP_MARKET", "TAKE_PROFIT_MARKET"), types)
            val marketRequest = http.requests.single { it.method == "POST" && http.param(it, "type") == "LIMIT" }
            val clientOrderId = http.param(marketRequest, "newClientOrderId")
            assertTrue(clientOrderId.orEmpty().length <= 36)
            assertEquals(1, store.positions(Kind.REAL, true).size)
        }

    @Test fun `stopFailureClosesPosition`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(stopCode = 400, closeFailures = 1, algoOrdersJson = "[]", flatAfterClose = true)
            val events = mutableListOf<OrderEvent>()
            val result = executor(http, store, notify = { events += it }).execute(proposalTap())
            assertTrue(result is ExecResult.Failed)
            assertTrue(events.any { it is OrderEvent.StopFailed })
            assertTrue(http.requests.any { it.method == "POST" && http.param(it, "reduceOnly") == "true" })
            assertTrue(store.positions(Kind.REAL, true).isEmpty())
        }

    private fun tpTap(
        price: Double,
        positionId: String = "real-1",
    ): ConfirmedTap = ConfirmedTap.fromBiometric("advice", now, ActionBinding.takeProfit("advice", positionId, price))

    @Test fun `take profit places a new tp order, removes the old one and remembers the price`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val http =
                http(
                    algoOrdersJson =
                        """
                        [{
                          "algoId":401,"orderType":"TAKE_PROFIT_MARKET","symbol":"LINKUSDT","side":"BUY",
                          "triggerPrice":"9.95","closePosition":true,"algoStatus":"NEW"
                        }]
                        """.trimIndent(),
                )
            val result = executor(http, store).setTakeProfit(tpTap(10.05), "real-1", 10.05, "advice")
            assertTrue(result.toString(), result is ExecResult.Done)
            assertTrue(http.requests.any { it.method == "POST" && http.param(it, "type") == "TAKE_PROFIT_MARKET" && http.param(it, "triggerPrice") == "10.05" })
            assertTrue(http.requests.any { it.method == "DELETE" && http.param(it, "algoId") == "401" })
            assertEquals(10.05, store.positions(Kind.REAL, true).single().tp, 0.0)
        }

    @Test fun `take profit on the losing side or with another tap is refused without an order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val http = http()
            val loss = executor(http, store).setTakeProfit(tpTap(10.40), "real-1", 10.40, "advice")
            assertTrue(loss is ExecResult.Blocked)
            val wrongTap = executor(http, store).setTakeProfit(tpTap(10.00), "real-1", 10.05, "advice")
            assertTrue(wrongTap is ExecResult.Failed)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `tighten stop refuses a looser stop`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val http = http()
            val result = executor(http, store).tightenStop(stopTap(newStop = 10.60), "real-1", 10.60, "advice")
            assertTrue(result is ExecResult.Blocked)
            assertEquals("H7", (result as ExecResult.Blocked).gate.blocks.single().rule)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `native and algo id collision does not preserve the old stop`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http =
                http(
                    openOrdersJson =
                        """
                        [{
                          "orderId":201,"symbol":"LINKUSDT","side":"BUY","type":"STOP_MARKET",
                          "stopPrice":"10.20","closePosition":true,"status":"NEW"
                        }]
                        """.trimIndent(),
                    algoOrdersJson = "[]",
                )
            val result = executor(http, store).tightenStop(stopTap(newStop = 10.10), "real-1", 10.10, "advice")
            assertTrue(result is ExecResult.Done)
            assertTrue(http.requests.any { it.method == "DELETE" && http.param(it, "orderId") == "201" })
        }

    @Test fun `tightening does not change the initial risk denominator`() =
        runBlocking {
            val initialRisk = 2.41 * 0.14
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(position().copy(initialRisk = initialRisk))
                }
            val tightened = executor(http(), store).tightenStop(stopTap(newStop = 10.10), "real-1", 10.10, "advice")
            assertTrue(tightened is ExecResult.Done)
            val closed = executor(http(fillQty = 2.41), store).closePosition(closeTap(), "real-1")
            assertTrue(closed is ExecResult.Done)
            val result = (closed as ExecResult.Done).position
            assertEquals(result.pnl!! / initialRisk, result.r!!, 1e-9)
        }

    @Test fun `fixed stop cannot replace a trailing stop`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http =
                http(
                    algoOrdersJson =
                        """
                        [{
                          "algoId":301,"orderType":"TRAILING_STOP_MARKET","symbol":"LINKUSDT","side":"BUY",
                          "activatePrice":"10.20","callbackRate":"1","closePosition":true,"algoStatus":"NEW"
                        }]
                        """.trimIndent(),
                )
            val result = executor(http, store).tightenStop(stopTap(newStop = 10.10), "real-1", 10.10, "advice")
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `partial close keeps stop at breakeven or better`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http = http(fillQty = 1.0)
            val result = executor(http, store).partialClose(partialTap(fraction = 0.5), "real-1", 0.5, "advice")
            assertTrue(result is ExecResult.Done)
            result as ExecResult.Done
            assertEquals(1.41, result.position.qty, 1e-9)
            assertEquals(10.20, result.position.stop, 1e-9)
            val order = http.requests.single { it.method == "POST" && http.param(it, "type") == "MARKET" }
            assertEquals("1.2", http.param(order, "quantity"))
            assertEquals("cp-c-advice", http.param(order, "newClientOrderId"))
        }

    @Test fun `stop advice biometric must match the exact action`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http = http()
            val wrongTap = ConfirmedTap.fromBiometric("advice", now, ActionBinding.stop("advice", "real-1", 10.10))
            val result = executor(http, store).partialClose(wrongTap, "real-1", 0.5, "advice")
            assertTrue(result is ExecResult.Failed)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `native trailing stop cannot authorize partial close`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http =
                http(
                    openOrdersJson =
                        """
                        [{
                          "orderId":9,"symbol":"LINKUSDT","side":"BUY","type":"TRAILING_STOP_MARKET",
                          "stopPrice":"0","activatePrice":"10.20","callbackRate":"1",
                          "closePosition":true,"status":"NEW"
                        }]
                        """.trimIndent(),
                    algoOrdersJson = "[]",
                )
            val result = executor(http, store).partialClose(partialTap(fraction = 0.5), "real-1", 0.5, "advice")
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `most protective existing stop is used for tightening`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http =
                http(
                    openOrdersJson =
                        """
                        [
                          {"orderId":9,"symbol":"LINKUSDT","side":"BUY","type":"STOP_MARKET","stopPrice":"10.10","closePosition":true,"status":"NEW"},
                          {"orderId":10,"symbol":"LINKUSDT","side":"BUY","type":"STOP_MARKET","stopPrice":"10.20","closePosition":true,"status":"NEW"}
                        ]
                        """.trimIndent(),
                    algoOrdersJson = "[]",
                )
            val result = executor(http, store).tightenStop(stopTap(newStop = 10.15), "real-1", 10.15, "advice")
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `partial close requires an actual exchange stop`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position(stop = 10.20)) }
            val http = http(algoOrdersJson = "[]")
            val result = executor(http, store).partialClose(partialTap(fraction = 0.5), "real-1", 0.5, "advice")
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `manual close preserves unknown adopted lifecycle pnl`() =
        runBlocking {
            val store =
                InMemoryFuturesStore().apply {
                    savePosition(position().copy(reconciliationUnknown = true))
                }
            val result = executor(http(fillQty = 2.41), store).closePosition(closeTap(), "real-1")
            assertTrue(result is ExecResult.Done)
            val closed = (result as ExecResult.Done).position
            assertTrue(closed.closedAt != null)
            assertEquals(null, closed.pnl)
            assertEquals(null, closed.r)
        }

    @Test fun `leverage mismatch does not block a risk reducing close`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val closeHttp = http(leverage = 5, fillQty = 2.41)
            val result = executor(closeHttp, store).closePosition(closeTap(), "real-1")
            assertFalse(closeHttp.requests.any { it.url.contains("/fapi/v1/leverage") })
            assertTrue(result is ExecResult.Done)
        }

    @Test fun `closePosition sends a reduce only market order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val http = http(fillQty = 2.41)
            val result = executor(http, store).closePosition(closeTap(), "real-1")
            assertTrue(result is ExecResult.Done)
            assertTrue((result as ExecResult.Done).position.closedAt != null)
            assertTrue(http.requests.any { it.method == "POST" && http.param(it, "reduceOnly") == "true" })
        }

    @Test fun `emergency stop cancels entry orders keeps stop and tp and disables scan`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { savePosition(position()) }
            val http =
                http(
                    positionsJson =
                        """
                        [{
                          "symbol":"LINKUSDT","positionAmt":"-2.41","entryPrice":"10.36",
                          "unRealizedProfit":"0","positionSide":"BOTH"
                        }]
                        """.trimIndent(),
                    algoOrdersJson =
                        """
                        [
                          {
                            "algoId":301,"orderType":"STOP_MARKET","symbol":"LINKUSDT","side":"BUY",
                            "triggerPrice":"10.20","closePosition":true,"reduceOnly":false,"algoStatus":"NEW"
                          },
                          {
                            "algoId":302,"orderType":"STOP_MARKET","symbol":"LINKUSDT","side":"SELL",
                            "triggerPrice":"10.10","closePosition":false,"reduceOnly":false,"algoStatus":"NEW"
                          }
                        ]
                        """.trimIndent(),
                    openOrdersJson =
                        """
                        [
                          {"orderId":1,"symbol":"LINKUSDT","side":"SELL","type":"MARKET","status":"NEW"},
                          {"orderId":2,"symbol":"LINKUSDT","side":"BUY","type":"STOP_MARKET","reduceOnly":false,"closePosition":true,"status":"NEW"},
                          {"orderId":201,"symbol":"LINKUSDT","side":"BUY","type":"STOP_MARKET","reduceOnly":true,"closePosition":true,"status":"NEW"},
                          {"orderId":202,"symbol":"LINKUSDT","side":"BUY","type":"TAKE_PROFIT_MARKET","reduceOnly":true,"closePosition":true,"status":"NEW"}
                        ]
                        """.trimIndent(),
                )
            var latched = false
            val events = mutableListOf<OrderEvent>()
            val result = executor(http, store, notify = { events += it }, latchEmergency = { latched = true }).emergencyStop()
            assertEquals(ExecResult.Stopped, result)
            assertTrue(latched)
            val cancelled =
                http.requests.filter { it.method == "DELETE" }
                    .map { http.param(it, "orderId") }
                    .filterNotNull()
            assertEquals(listOf("1"), cancelled)
            assertTrue(
                http.requests.any { it.method == "DELETE" && it.url.contains("/fapi/v1/algoOrder") && http.param(it, "algoId") == "302" },
            )
            assertTrue(events.any { it is OrderEvent.EmergencyStopped })
            assertTrue(store.journal(10).any { it.text.contains("scan disabled", ignoreCase = true) })
        }

    @Test fun `a different margin mode is set to the configured one before the order`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(marginType = "ISOLATED")
            val result = executor(http, store).execute(proposalTap())
            assertTrue("was $result", result is ExecResult.Done)
            val set = http.requests.indexOfFirst { it.method == "POST" && it.url.contains("/fapi/v1/marginType") }
            val entry = http.requests.indexOfFirst { it.method == "POST" && it.url.contains("/fapi/v1/order") && http.param(it, "type") == "LIMIT" }
            assertEquals("CROSSED", http.param(http.requests[set], "marginType"))
            assertTrue(set in 0 until entry)
        }

    @Test fun `new symbol uses symbol config when position risk has no row`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val result = executor(http(positionsJson = "[]"), store).execute(proposalTap())
            assertTrue(result is ExecResult.Done)
        }

    @Test fun `emergency stop continues after a cancellation failure`() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val http =
                http(
                    openOrdersJson =
                        """
                        [
                          {"orderId":1,"symbol":"LINKUSDT","side":"SELL","type":"MARKET","status":"NEW"},
                          {"orderId":2,"symbol":"LINKUSDT","side":"SELL","type":"MARKET","status":"NEW"}
                        ]
                        """.trimIndent(),
                    algoOrdersJson = "[]",
                    cancelFailures = setOf(1L),
                )
            val events = mutableListOf<OrderEvent>()
            val result = executor(http, store, notify = { events += it }).emergencyStop()
            assertTrue(result is ExecResult.Failed)
            assertTrue(events.any { it is OrderEvent.EmergencyFailed })
            assertFalse(events.any { it is OrderEvent.EmergencyStopped })
            assertTrue(http.requests.any { it.method == "DELETE" && http.param(it, "orderId") == "2" })
            assertTrue(store.journal(10).any { it.text.contains("failures=1") })
        }

    @Test fun `emergency key failure reports failure after latching`() =
        runBlocking {
            var latched = false
            val events = mutableListOf<OrderEvent>()
            val result =
                executor(
                    http(withdrawEnabled = true),
                    baseUrl = "https://fapi.binance.com",
                    notify = { events += it },
                    latchEmergency = { latched = true },
                ).emergencyStop()
            assertTrue(result is ExecResult.Failed)
            assertTrue(latched)
            assertTrue(events.any { it is OrderEvent.EmergencyFailed })
            assertFalse(events.any { it is OrderEvent.EmergencyStopped })
        }

    @Test fun `account in hedge mode blocks`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(dual = true)
            val result = executor(http, store).execute(proposalTap())
            assertTrue(result is ExecResult.Blocked)
            assertFalse(http.requests.any { it.method == "POST" })
        }

    @Test fun `a different exchange leverage is set to the configured one before the order`() =
        runBlocking {
            // Binance keeps leverage per symbol (new symbols often 20x); every scan picks another symbol.
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(leverage = 20)
            val result = executor(http, store).execute(proposalTap())
            assertTrue("was $result", result is ExecResult.Done)
            val set = http.requests.indexOfFirst { it.method == "POST" && it.url.contains("/fapi/v1/leverage") }
            val entry = http.requests.indexOfFirst { it.method == "POST" && it.url.contains("/fapi/v1/order") && http.param(it, "type") == "LIMIT" }
            assertEquals("10", http.param(http.requests[set], "leverage"))
            assertTrue(set in 0 until entry)
        }

    @Test fun `leverage the exchange refuses blocks the order with a plain reason`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http(leverage = 20, leverageCode = 400)
            val result = executor(http, store).execute(proposalTap())
            assertTrue("was $result", result is ExecResult.Blocked)
            assertEquals("account_set_failed", (result as ExecResult.Blocked).gate.blocks.single().code)
            assertFalse(http.requests.any { it.method == "POST" && it.url.contains("/fapi/v1/order") })
        }

    @Test fun `matching leverage and margin are not set again`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            executor(http, store).execute(proposalTap())
            assertFalse(http.requests.any { it.url.contains("/fapi/v1/leverage") || it.url.contains("/fapi/v1/marginType") })
        }

    @Test fun `every order and gate decision is audited without amounts`() =
        runBlocking {
            val store = InMemoryFuturesStore().apply { saveProposal(proposal()) }
            val http = http()
            val audit = mutableListOf<String>()
            executor(http, store, audit = { audit += it }).execute(proposalTap())
            assertTrue(audit.any { it.contains("gate", ignoreCase = true) })
            assertTrue(audit.any { it.contains("limit", ignoreCase = true) })
            assertTrue(audit.any { it.contains("stop", ignoreCase = true) })
            assertTrue(audit.any { it.contains("tp", ignoreCase = true) })
            assertFalse(audit.any { it.contains("6.76") || it.contains("2.41") || it.contains("secret") })
        }
}
