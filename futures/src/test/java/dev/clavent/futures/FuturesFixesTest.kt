package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test for each futures error found by running the code on 2026-12-30. No real exchange is reached. */
class FuturesFixesTest {
    private var now = 1_700_000_000_000L
    private val base = { "https://testnet.binancefuture.com" }

    @Test fun `a coin worth less than a cent keeps its digits in the reasons`() {
        assertEquals("0.00712", price(0.00712))
        assertEquals("0.00000712", price(0.00000712))
        assertEquals("65000.12", price(65_000.123))
        assertEquals("0.00", price(0.0))
        val calm = AccountState(1000.0, 1000.0, 0, 0, null, 0, 0, emptySet())
        val input = GateInput("1000PEPEUSDT", Side.LONG, 0.00712, 0.00700, 0.00800, 0.00699, Trend.UP, 0.0004, null, 0.00698, 1.0, 1.0)
        val low = OrderGate.check(input, calm, RuleSet()).blocks.first { it.code == "r7b_low" }
        assertEquals("0.00012", low.args.first())
    }

    @Test fun `a closed day stays closed after money is taken out`() {
        var equity = 1000.0
        val moves = mutableListOf<Pair<Long, Double>>()
        val exchange = FakeExchange { now }
        exchange.before = { call ->
            when {
                call.path == "/fapi/v2/account" ->
                    HttpResponse(200, """{"totalMarginBalance":"$equity","totalWalletBalance":"$equity","availableBalance":"$equity","totalUnrealizedProfit":"0"}""")
                call.path == "/fapi/v1/income" && call.params["incomeType"] == "TRANSFER" -> {
                    val since = call.params.getValue("startTime").toLong()
                    val rows =
                        moves.filter { it.first >= since }.withIndex().joinToString(",", "[", "]") { (i, t) ->
                            """{"symbol":"","asset":"USDT","income":"${t.second}","time":${t.first},"incomeType":"TRANSFER","tranId":$i}"""
                        }
                    HttpResponse(200, rows)
                }
                else -> null
            }
        }
        val client = BinanceFutures(exchange, base, { "k" to "s" }, { now })
        val sync = AccountSync(client, InMemoryFuturesStore(), { RuleSet(h4DailyLossPct = 5.0) }) { now }

        fun look(value: Double): AccountState {
            now += 60_000
            equity = value
            return runBlocking { sync.sync() }
        }
        look(1000.0)
        runBlocking { sync.captureDayStart(true) }
        assertTrue(look(940.0).dailyLossBlocked)
        assertTrue(look(980.0).dailyLossBlocked)
        moves += now + 30_000 to -100.0
        assertTrue(look(880.0).dailyLossBlocked)
        moves += now + 30_000 to 500.0
        assertTrue(look(1380.0).dailyLossBlocked)
    }

    private fun row(
        id: Int,
        asset: String,
        income: String,
        time: Long,
    ) = """{"symbol":"LINKUSDT","asset":"$asset","income":"$income","time":$time,"incomeType":"COMMISSION","tranId":$id}"""

    private fun client(answer: (String) -> String) =
        BinanceFutures(
            object : Http {
                override fun request(
                    method: String,
                    url: String,
                    headers: Map<String, String>,
                    body: String?,
                ) = HttpResponse(200, answer(url))
            },
            base,
            { "k" to "s" },
            { now },
        )

    @Test fun `a page with a row left out still leads to the next page`() {
        val start = now - 10_000
        var pages = 0
        val c =
            client { url ->
                when {
                    "premiumIndex" in url -> """{"symbol":"BNBUSDT","markPrice":"600","time":$now}"""
                    pages++ == 0 -> (0 until 1000).joinToString(",", "[", "]") { row(it, if (it == 5) "XYZ" else "USDT", "-0.01", start + it) }
                    else -> (999 until 1010).joinToString(",", "[", "]") { row(it, "USDT", "-0.01", start + it) }
                }
            }
        assertEquals(1010, c.income(start, listOf("COMMISSION")).size)
        assertEquals(2, pages)
    }

    @Test fun `a fee paid in BNB is counted in USDT`() {
        val c = client { url -> if ("premiumIndex" in url) """{"symbol":"BNBUSDT","markPrice":"600","time":$now}""" else "[" + row(1, "BNB", "-0.002", now - 10) + "]" }
        assertEquals(-1.2, c.income(now - 1_000, listOf("COMMISSION")).single().income, 1e-9)
    }
}
