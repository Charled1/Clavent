package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BinanceFuturesTest {
    private val key = "api-key" to "super-secret"
    private val now = 1_700_000_000_000L

    private data class Sent(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: String?,
    )

    private class FakeHttp(
        vararg responses: HttpResponse,
    ) : Http {
        private val queue = responses.toMutableList()
        val sent = mutableListOf<Sent>()

        override fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): HttpResponse {
            sent += Sent(method, url, headers, body)
            return queue.removeAt(0)
        }
    }

    private class ThrowingHttp : Http {
        override fun request(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): HttpResponse = throw IOException("offline")
    }

    private fun client(
        http: Http,
        baseUrl: String = "https://testnet.binancefuture.com",
        credentials: Pair<String, String>? = key,
    ) = BinanceFutures(http, { baseUrl }, { credentials }, { now })

    @Test fun `income caps old positions at eighty days and keeps recent starts`() {
        val cutoff = now - 80L * 86_400_000
        val types = listOf("REALIZED_PNL", "COMMISSION", "FUNDING_FEE", "TRANSFER")
        for (start in listOf(cutoff - 1, cutoff, now - 60_000)) {
            val http = FakeHttp(*Array(types.size) { HttpResponse(200, "[]") })
            client(http).income(start, types)
            assertEquals(types.size, http.sent.size)
            http.sent.forEach {
                assertTrue(it.url.contains("startTime=${maxOf(start, cutoff)}&"))
                assertTrue(it.url.contains("endTime=$now&"))
            }
        }
    }

    @Test fun `sign matches the Binance docs vector`() {
        val query =
            "symbol=LTCBTC&side=BUY&type=LIMIT&timeInForce=GTC&quantity=1&price=0.1&recvWindow=5000&timestamp=1499827319559"
        assertEquals(
            "c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71",
            BinanceFutures.sign(query, "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j"),
        )
    }

    @Test fun `klines parse to candles`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """[[1700000000000,"100.1","101.2","99.9","100.5","12.3",1700000059999,"1200",42]]""",
                ),
            )
        val candles = client(http).klines("BTCUSDT", Timeframe.H1, 10)
        assertEquals(1, candles.size)
        assertEquals(Candle(1_700_000_000_000L, 100.1, 101.2, 99.9, 100.5, 12.3), candles.single())
        assertTrue(http.sent.single().url.contains("interval=1h"))
        assertTrue(http.sent.single().url.contains("limit=10"))
    }

    @Test fun `symbol info reads LOT_SIZE stepSize and MIN_NOTIONAL`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    {"symbols":[{"symbol":"BTCUSDT","status":"TRADING","filters":[
                      {"filterType":"LOT_SIZE","stepSize":"0.001"},
                      {"filterType":"PRICE_FILTER","tickSize":"0.1"},
                      {"filterType":"MIN_NOTIONAL","notional":"5"}
                    ]}]}
                    """.trimIndent(),
                ),
            )
        val info = client(http).symbolInfo("BTCUSDT")
        assertEquals(SymbolInfo("BTCUSDT", 0.001, 0.1, 5.0, true), info)
    }

    @Test fun `invalid symbol filters become typed bad data`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    {"symbols":[{"symbol":"BTCUSDT","status":"TRADING","filters":[
                      {"filterType":"LOT_SIZE","stepSize":"0"},
                      {"filterType":"PRICE_FILTER","tickSize":"0.1"},
                      {"filterType":"MIN_NOTIONAL","notional":"5"}
                    ]}]}
                    """.trimIndent(),
                ),
            )
        assertThrows(BinanceError.BadData::class.java) { client(http).symbolInfo("BTCUSDT") }
    }

    @Test fun `ticker and mark price parse public values`() {
        val tickerHttp = FakeHttp(HttpResponse(200, """{"priceChangePercent":"-1.25"}"""))
        assertEquals(-1.25, client(tickerHttp).ticker24hPct("BTCUSDT"), 1e-9)
        val markHttp = FakeHttp(HttpResponse(200, """{"markPrice":"100.25"}"""))
        assertEquals(100.25, client(markHttp).markPrice("BTCUSDT"), 1e-9)
    }

    @Test fun `batch mark prices filter one premium index call to the requested symbols`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    [{"symbol":"BTCUSDT","markPrice":"100.5"},
                     {"symbol":"ETHUSDT","markPrice":"50.25"},
                     {"symbol":"SOLUSDT","markPrice":"10"}]
                    """.trimIndent(),
                ),
            )
        val prices = client(http).markPrices(setOf("BTCUSDT", "SOLUSDT"))
        assertEquals(mapOf("BTCUSDT" to 100.5, "SOLUSDT" to 10.0), prices)
        assertEquals(1, http.sent.size)
        assertTrue(http.sent.single().url.contains("/fapi/v1/premiumIndex"))
        assertFalse(http.sent.single().url.contains("symbol="))
    }

    @Test fun singleMarkRequestsOnlyItsOwnSymbol() {
        val http = FakeHttp(HttpResponse(200, """{"symbol":"SOLUSDT","markPrice":"100.25"}"""))
        assertEquals(mapOf("SOLUSDT" to 100.25), client(http).markPrices(setOf("solusdt", "SOLUSDT")))
        assertTrue(http.sent.single().url.contains("symbol=SOLUSDT"))
        val wrong = FakeHttp(HttpResponse(200, """{"symbol":"BTCUSDT","markPrice":"100.25"}"""))
        assertThrows(BinanceError.BadData::class.java) { client(wrong).markPrices(setOf("SOLUSDT")) }
    }

    @Test fun `batch mark prices with no symbols makes no request`() {
        val http = FakeHttp()
        assertTrue(client(http).markPrices(emptySet()).isEmpty())
        assertTrue(http.sent.isEmpty())
    }

    @Test fun `clientErrorsBecomeTypedFailures`() {
        assertThrows(BinanceError.RateLimited::class.java) {
            client(FakeHttp(HttpResponse(429, ""))).klines("BTCUSDT", Timeframe.H1, 10)
        }
        assertThrows(BinanceError.RateLimited::class.java) {
            client(FakeHttp(HttpResponse(418, """{"code":-2019,"msg":"banned"}"""))).klines("BTCUSDT", Timeframe.H1, 10)
        }
        assertThrows(BinanceError.ClockSkew::class.java) {
            client(FakeHttp(HttpResponse(400, """{"code":-1021,"msg":"timestamp"}"""))).klines("BTCUSDT", Timeframe.H1, 10)
        }
        val rejected =
            assertThrows(BinanceError.Rejected::class.java) {
                client(FakeHttp(HttpResponse(400, """{"code":-2019,"msg":"margin is insufficient"}"""))).klines("BTCUSDT", Timeframe.H1, 10)
            }
        assertEquals(-2019, rejected.code)
        assertEquals("margin is insufficient", rejected.msg)
        assertThrows(BinanceError.BadData::class.java) {
            client(FakeHttp(HttpResponse(200, "not-json"))).klines("BTCUSDT", Timeframe.H1, 10)
        }
    }

    @Test fun `income history paginates full pages`() {
        val first =
            (1..1000).joinToString(",", "[", "]") { index ->
                """{"symbol":"BTCUSDT","income":"0.01","time":${now - 2_000 + index},"tranId":$index}"""
            }
        val second =
            """[{"symbol":"BTCUSDT","income":"0.02","time":${now - 500},"tranId":1001}]"""
        val http = FakeHttp(HttpResponse(200, first), HttpResponse(200, second))
        val rows = client(http).income(now - 2_000)
        assertEquals(1001, rows.size)
        assertEquals(2, http.sent.size)
        // From the last row's own millisecond: another row of it may stand on the next page.
        assertTrue(http.sent[1].url.contains("startTime=${now - 1_000}"))
    }

    @Test fun `operation snapshot keeps endpoint and credentials stable`() =
        runBlocking {
            var endpoint = "https://testnet.binancefuture.com"
            var credentials = key
            val http =
                FakeHttp(
                    HttpResponse(
                        200,
                        """{"totalMarginBalance":"6.76","totalWalletBalance":"6.5","availableBalance":"5","totalUnrealizedProfit":"0"}""",
                    ),
                )
            val client = BinanceFutures(http, { endpoint }, { credentials }, { now })
            val originalContextId = client.contextId()
            val snapshotId =
                client.withSnapshot { scoped, id ->
                    endpoint = "https://fapi.binance.com"
                    credentials = "other-key" to "other-secret"
                    scoped.account()
                    id
                }
            assertEquals(originalContextId, snapshotId)
            assertNotEquals(originalContextId, client.contextId())
            assertTrue(http.sent.single().url.startsWith("https://testnet.binancefuture.com/"))
            assertEquals(key.first, http.sent.single().headers["X-MBX-APIKEY"])
        }

    @Test fun `network failures become typed failures`() {
        assertThrows(BinanceError.Network::class.java) {
            client(ThrowingHttp()).klines("BTCUSDT", Timeframe.H1, 10)
        }
    }

    @Test fun `withdraw enabled key is rejected`() {
        val http = FakeHttp(HttpResponse(200, """{"enableWithdrawals":true,"enableFutures":true}"""))
        assertEquals(KeyCheck.WithdrawEnabled, client(http, baseUrl = "https://fapi.binance.com").checkKey())
        assertTrue(http.sent.single().url.startsWith("https://api.binance.com/sapi/v1/account/apiRestrictions"))
    }

    @Test fun `futures disabled key is rejected`() {
        val http = FakeHttp(HttpResponse(200, """{"enableWithdrawals":false,"enableFutures":false}"""))
        assertEquals(KeyCheck.FuturesDisabled, client(http, baseUrl = "https://fapi.binance.com").checkKey())
    }

    @Test fun `valid real key is accepted`() {
        val http = FakeHttp(HttpResponse(200, """{"enableWithdrawals":false,"enableFutures":true}"""))
        assertEquals(KeyCheck.Ok, client(http, baseUrl = "https://fapi.binance.com").checkKey())
    }

    @Test fun `demo testnet skips the restrictions check`() {
        val http = FakeHttp()
        assertEquals(KeyCheck.SkippedOnTestnet, client(http, baseUrl = "https://demo-fapi.binance.com").checkKey())
        assertTrue(http.sent.isEmpty())
    }

    @Test fun `testnet skips the restrictions check`() {
        val http = FakeHttp()
        assertEquals(KeyCheck.SkippedOnTestnet, client(http).checkKey())
        assertTrue(http.sent.isEmpty())
    }

    @Test fun `signed requests carry X-MBX-APIKEY and never put the secret in the url or logs`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    {
                      "totalMarginBalance":"6.76","totalWalletBalance":"6.50",
                      "availableBalance":"5.00","totalUnrealizedProfit":"0.26"
                    }
                    """.trimIndent(),
                ),
            )
        val account = client(http).account()
        val sent = http.sent.single()
        assertEquals("GET", sent.method)
        assertEquals(key.first, sent.headers["X-MBX-APIKEY"])
        assertFalse(sent.url.contains(key.second))
        assertFalse(sent.url.contains(key.first))
        assertTrue(sent.url.contains("timestamp=$now"))
        assertTrue(sent.url.contains("recvWindow=5000"))
        assertTrue(sent.url.contains("signature="))
        assertEquals(6.76, account.marginBalance, 1e-9)
        assertEquals(6.5, account.walletBalance, 1e-9)
    }

    @Test fun `account positions orders mode and income parse`() {
        val positionsHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    [{
                      "symbol":"BTCUSDT","positionAmt":"0.50","entryPrice":"100",
                      "unRealizedProfit":"1.25","positionSide":"BOTH"
                    }]
                    """.trimIndent(),
                ),
            )
        val position = client(positionsHttp).positions().single()
        assertEquals("BTCUSDT", position.symbol)
        assertEquals(Side.LONG, position.side)
        assertEquals(0.5, position.qty, 1e-9)

        val ordersHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    [{
                      "orderId":12,"symbol":"BTCUSDT","side":"SELL","type":"STOP_MARKET",
                      "stopPrice":"95","price":"0","reduceOnly":true,"closePosition":true,"status":"NEW"
                    }]
                    """.trimIndent(),
                ),
            )
        val order = client(ordersHttp).openOrders().single()
        assertEquals(12L, order.orderId)
        assertEquals("STOP_MARKET", order.type)
        assertTrue(order.closePosition)

        val modeHttp = FakeHttp(HttpResponse(200, """{"dualSidePosition":true}"""))
        assertTrue(client(modeHttp).positionMode())

        val incomeHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """[{"symbol":"BTCUSDT","income":"-0.50","time":1700000000000,"tradeId":99}]""",
                ),
            )
        val income = client(incomeHttp).income(1_600_000_000_000L).single()
        assertEquals(-0.5, income.income, 1e-9)
        assertEquals("99", income.tradeId)
    }

    @Test fun `limit and close orders send the expected parameters`() {
        val marketHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """{"orderId":123,"symbol":"BTCUSDT","side":"BUY","executedQty":"0.5","avgPrice":"100.2","status":"FILLED"}""",
                ),
            )
        client(marketHttp).limitOrder("BTCUSDT", Side.LONG, 0.5, 100.25, 1_700_014_400_999L, "cp-1")
        assertFalse(marketHttp.sent.single().url.contains("?"))
        assertTrue(marketHttp.sent.single().body!!.contains("side=BUY"))
        assertTrue(marketHttp.sent.single().body!!.contains("type=LIMIT&timeInForce=GTD&price=100.25&quantity=0.5&goodTillDate=1700014400000"))
        assertFalse(marketHttp.sent.single().body!!.contains(key.second))
        val unsignedBody = marketHttp.sent.single().body!!.substringBeforeLast("&signature=")
        assertEquals(
            BinanceFutures.sign(unsignedBody, key.second),
            marketHttp.sent.single().body!!.substringAfterLast("signature="),
        )

        val closeHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """{"orderId":124,"symbol":"BTCUSDT","side":"SELL","executedQty":"0.5","avgPrice":"101.0","status":"FILLED"}""",
                ),
            )
        client(closeHttp).closeMarket("BTCUSDT", Side.LONG, 0.5)
        assertFalse(closeHttp.sent.single().url.contains("?"))
        assertTrue(closeHttp.sent.single().body!!.contains("side=SELL"))
        assertTrue(closeHttp.sent.single().body!!.contains("reduceOnly=true"))
    }

    @Test fun `trailing algo orders parse without a fixed trigger`() {
        val http =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    [{
                      "algoId":401,"orderType":"TRAILING_STOP_MARKET","symbol":"BTCUSDT","side":"SELL",
                      "algoStatus":"NEW","activatePrice":"90","callbackRate":"1","closePosition":true
                    }]
                    """.trimIndent(),
                ),
            )
        val order = client(http).openAlgoOrders().single()
        assertFalse(order.fixedStopKnown)
        assertEquals(90.0, order.activatePrice!!, 1e-9)
        assertEquals(1.0, order.callbackRate!!, 1e-9)
    }

    @Test fun `all close-side conditional algo types are protective`() {
        val position = ExchangePosition("BTCUSDT", Side.LONG, 1.0, 100.0, 0.0)
        listOf("STOP_MARKET", "STOP", "TAKE_PROFIT_MARKET", "TAKE_PROFIT", "TRAILING_STOP_MARKET").forEach { type ->
            val order =
                ExchangeOrder(
                    orderId = 1L,
                    symbol = "BTCUSDT",
                    side = "SELL",
                    type = type,
                    stopPrice = 95.0,
                    price = 0.0,
                    reduceOnly = true,
                    closePosition = false,
                    status = "NEW",
                    algo = true,
                )
            assertTrue(type, order.isProtectiveFor(position))
            assertFalse(type, order.copy(side = "BUY").isProtectiveFor(position))
            assertFalse(type, order.copy(reduceOnly = false).isProtectiveFor(position))
        }
    }

    @Test fun `algo orders and symbol configuration use current endpoints`() {
        val algoHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """
                    [{
                      "algoId":301,"clientAlgoId":"stop-1","algoType":"CONDITIONAL","orderType":"STOP_MARKET",
                      "symbol":"BTCUSDT","side":"SELL","positionSide":"BOTH","quantity":"0",
                      "algoStatus":"NEW","triggerPrice":"95","price":"0","closePosition":true,"reduceOnly":false
                    }]
                    """.trimIndent(),
                ),
            )
        val algo = client(algoHttp).openAlgoOrders().single()
        assertEquals(301L, algo.orderId)
        assertTrue(algo.algo)
        assertTrue(algo.closePosition)
        assertEquals(95.0, algo.stopPrice, 1e-9)

        val configHttp =
            FakeHttp(
                HttpResponse(
                    200,
                    """[{"symbol":"BTCUSDT","marginType":"CROSSED","isAutoAddMargin":false,"leverage":10}]""",
                ),
            )
        val config = client(configHttp).symbolConfig("BTCUSDT")
        assertEquals(10, config.leverage)
        assertEquals("CROSSED", config.marginType)

        val cancelHttp = FakeHttp(HttpResponse(200, """{"algoId":301,"code":"200","msg":"success"}"""))
        client(cancelHttp).cancelAlgoOrder(301L)
        assertTrue(cancelHttp.sent.single().url.contains("/fapi/v1/algoOrder?"))
        assertTrue(cancelHttp.sent.single().url.contains("algoId=301"))
    }

    @Test fun `stop take profit and cancel use closePosition orders`() {
        val stopHttp = FakeHttp(HttpResponse(200, """{"algoId":201,"algoStatus":"NEW"}"""))
        assertEquals("201", client(stopHttp).stopMarketClose("BTCUSDT", Side.LONG, 95.0))
        assertTrue(stopHttp.sent.single().body!!.contains("type=STOP_MARKET"))
        assertTrue(stopHttp.sent.single().body!!.contains("algoType=CONDITIONAL"))
        assertTrue(stopHttp.sent.single().body!!.contains("triggerPrice=95"))
        assertFalse(stopHttp.sent.single().url.contains("?"))
        assertTrue(stopHttp.sent.single().body!!.contains("closePosition=true"))

        val tpHttp = FakeHttp(HttpResponse(200, """{"algoId":202,"algoStatus":"NEW"}"""))
        assertEquals("202", client(tpHttp).takeProfitClose("BTCUSDT", Side.LONG, 110.0))
        assertTrue(tpHttp.sent.single().body!!.contains("type=TAKE_PROFIT_MARKET"))

        val cancelHttp = FakeHttp(HttpResponse(200, """{"orderId":201,"status":"CANCELED"}"""))
        client(cancelHttp).cancelOrder("BTCUSDT", 201L)
        assertEquals("DELETE", cancelHttp.sent.single().method)
        assertTrue(cancelHttp.sent.single().url.contains("orderId=201"))
    }
}
