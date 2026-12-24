package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopSymbolsTest {
    private fun info(vararg rows: Triple<String, String, String>): String =
        rows.joinToString(",", """{"symbols":[""", "]}") { (symbol, contract, status) ->
            val quote = if (symbol.endsWith("USDT")) "USDT" else "USDC"
            val base = symbol.removeSuffix(quote)
            """{"symbol":"$symbol","baseAsset":"$base","quoteAsset":"$quote","contractType":"$contract","status":"$status"}"""
        }

    private fun perp(symbol: String) = Triple(symbol, "PERPETUAL", "TRADING")

    private fun tickers(vararg rows: Pair<String, String>): String =
        rows.joinToString(",", "[", "]") { (symbol, volume) -> """{"symbol":"$symbol","quoteVolume":"$volume"}""" }

    @Test fun ranksByQuoteVolume() {
        val result =
            TopSymbols.rank(
                tickers("AUSDT" to "10", "BUSDT" to "30", "CUSDT" to "20"),
                info(perp("AUSDT"), perp("BUSDT"), perp("CUSDT")),
                n = 2,
            )
        assertEquals(listOf("BUSDT", "CUSDT"), result)
    }

    @Test fun filtersNonPerpetualNonUsdtAndHalted() {
        val result =
            TopSymbols.rank(
                tickers("BTCUSDT" to "1", "ETHUSDT_241227" to "9", "BTCUSDC" to "9", "OLDUSDT" to "9"),
                info(
                    perp("BTCUSDT"),
                    Triple("ETHUSDT_241227", "CURRENT_QUARTER", "TRADING"),
                    perp("BTCUSDC"),
                    Triple("OLDUSDT", "PERPETUAL", "SETTLING"),
                ),
            )
        assertEquals(listOf("BTCUSDT"), result)
    }

    @Test fun dropsStableBases() {
        val result = TopSymbols.rank(tickers("USDCUSDT" to "99", "BTCUSDT" to "1"), info(perp("USDCUSDT"), perp("BTCUSDT")))
        assertEquals(listOf("BTCUSDT"), result)
    }

    @Test fun badVolumeRowSkipped() {
        val result = TopSymbols.rank(tickers("AUSDT" to "", "BUSDT" to "5"), info(perp("AUSDT"), perp("BUSDT")))
        assertEquals(listOf("BUSDT"), result)
    }

    @Test fun clientCallsBothPublicEndpoints() {
        val http = FakeFuturesHttp()
        http.respond = { req ->
            when {
                req.url.contains("/fapi/v1/ticker/24hr") -> HttpResponse(200, tickers("BTCUSDT" to "2", "ETHUSDT" to "3"))
                req.url.contains("/fapi/v1/exchangeInfo") -> HttpResponse(200, info(perp("BTCUSDT"), perp("ETHUSDT")))
                else -> error("unexpected ${req.url}")
            }
        }
        val client = BinanceFutures(http, { "https://demo-fapi.binance.com" }, { "k" to "s" }, { 0L })
        assertEquals(listOf("ETHUSDT", "BTCUSDT"), client.topUsdtPerpetuals())
        assertEquals(2, http.requests.size)
        assertTrue(http.requests.all { it.method == "GET" })
        assertFalse(http.requests.any { it.headers.containsKey("X-MBX-APIKEY") })
    }
}
