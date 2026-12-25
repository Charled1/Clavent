package dev.clavent.invest.price

import dev.clavent.invest.AssetClass
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.LocalDate

class PriceReadersTest {
    private fun sample(name: String): String = javaClass.getResource("/invest/$name")!!.readText()

    private class Recorder(
        val answer: (HttpRequest) -> Result<String>,
    ) : HttpGet {
        val calls = mutableListOf<HttpRequest>()

        override suspend fun get(req: HttpRequest): Result<String> {
            calls += req
            return answer(req)
        }
    }

    private fun eq(
        expected: String,
        actual: BigDecimal,
    ) = assertEquals(0, BigDecimal(expected).compareTo(actual))

    @Test fun yahooParsesThyao() =
        runBlocking {
            val http = Recorder { Result.success(sample("yahoo-thyao.json")) }
            val q = YahooReader(http).read(listOf("THYAO.IS")).getValue("THYAO.IS")
            eq("309.75", q.price)
            assertEquals("TRY", q.currency)
            assertEquals("yahoo", q.source)
            assertTrue(http.calls.single().url.contains("/v8/finance/chart/THYAO.IS"))
            assertEquals("THYAO.IS", YahooReader.ticker(AssetClass.BIST, "THYAO"))
            assertEquals("GC=F", YahooReader.ticker(AssetClass.GOLD, "XAU"))
            assertEquals("SI=F", YahooReader.ticker(AssetClass.COMMODITY, "XAG"))
            assertEquals("USDTRY=X", YahooReader.ticker(AssetClass.COMMODITY, "USDTRY"))
        }

    @Test fun binanceParsesMany() =
        runBlocking {
            val http = Recorder { Result.success(sample("binance-btc.json")) }
            val quotes = BinanceReader(http).read(listOf("BTC", "ETH"))
            eq("60690.11", quotes.getValue("BTC").price)
            eq("1706.43", quotes.getValue("ETH").price)
            assertEquals("USD", quotes.getValue("BTC").currency)
            assertEquals(1, http.calls.size)
            assertTrue(http.calls.single().url.contains("symbols="))
        }

    @Test fun tefasPicksLatestRow() =
        runBlocking {
            val http = Recorder { Result.success(sample("tefas-tte.json")) }
            val q = TefasReader(http).read(listOf("TTE")).getValue("TTE")
            eq("0.904101", q.price)
            assertEquals(LocalDate.parse("2026-11-26"), q.at.toLocalDate())
            val req = http.calls.single()
            val month = TefasReader(http).history("TTE")
            assertEquals(q.price, month.last().second)
            assertEquals(month.map { it.first }.sorted(), month.map { it.first })
            assertTrue(req.url.endsWith("/api/funds/fonFiyatBilgiGetir"))
            assertTrue(req.body!!.contains("\"fonKodu\":\"TTE\""))
            assertTrue(req.body!!.contains("\"periyod\":1}"))
            TefasReader(http).history("TTE", 60)
            assertTrue(http.calls.last().body!!.contains("\"periyod\":60}"))
        }

    @Test fun brokenResponseIsMissingNotThrow() =
        runBlocking {
            for (answer in listOf(Result.success("<html>"), Result.failure<String>(IOException("down")))) {
                val http = Recorder { answer }
                assertTrue(YahooReader(http).read(listOf("THYAO.IS")).isEmpty())
                assertTrue(BinanceReader(http).read(listOf("BTC")).isEmpty())
                assertTrue(TefasReader(http).read(listOf("TTE")).isEmpty())
            }
        }

    @Test fun oneSymbolFailsOthersSurvive() =
        runBlocking {
            val http =
                Recorder { req ->
                    if (req.url.contains("ASELS")) Result.failure(IOException("404")) else Result.success(sample("yahoo-thyao.json"))
                }
            val quotes = YahooReader(http).read(listOf("ASELS.IS", "THYAO.IS"))
            assertEquals(setOf("THYAO.IS"), quotes.keys)
        }
}
