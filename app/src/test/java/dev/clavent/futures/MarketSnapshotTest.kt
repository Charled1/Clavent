package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketSnapshotTest {
    @Test fun `halted symbol has no market snapshot`() =
        runBlocking {
            val http =
                FakeFuturesHttp().apply {
                    respond = { request ->
                        when {
                            request.url.contains("/fapi/v1/klines") -> {
                                val count = if (request.url.contains("interval=4h")) 30 else 1
                                val rows =
                                    (0 until count).joinToString(",") { index ->
                                        """[${index + 1},"100","101","99","100","1"]"""
                                    }
                                HttpResponse(200, "[$rows]")
                            }
                            request.url.contains("/fapi/v1/exchangeInfo") ->
                                HttpResponse(
                                    200,
                                    """
                                    {"symbols":[{"symbol":"BTCUSDT","status":"BREAK","filters":[
                                      {"filterType":"LOT_SIZE","stepSize":"0.01"},
                                      {"filterType":"PRICE_FILTER","tickSize":"0.1"},
                                      {"filterType":"MIN_NOTIONAL","notional":"5"}
                                    ]}]}
                                    """.trimIndent(),
                                )
                            request.url.contains("/fapi/v1/ticker/24hr") -> HttpResponse(200, """{"priceChangePercent":"1"}""")
                            else -> error("unexpected request")
                        }
                    }
                }
            val client = BinanceFutures(http, { "https://testnet.binancefuture.com" }, { null })
            assertNull(loadMarketSnapshot(client, "BTCUSDT"))
            assertTrue(http.requests.any { it.url.contains("/fapi/v1/exchangeInfo") })
            assertTrue(http.requests.isNotEmpty())
        }
}
