package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0103: the limits on loss follow the value in force, and the exchange's forced close kept beyond the stop. */
class LossLimitsTest {
    private val day = 24 * 3_600_000L
    private var now = 1_700_000_000_000L
    private val exchange = FakeExchange { now }
    private val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
    private val store = InMemoryFuturesStore()
    private var rules = RuleSet(h4DailyLossPct = 10.0)
    private val sync = AccountSync(client, store, { rules }) { now }
    private var equity = 1_000.0
    private val transfers = mutableListOf<Pair<Long, Double>>()

    init {
        exchange.before = { call ->
            when {
                call.path == "/fapi/v2/account" ->
                    HttpResponse(200, """{"totalMarginBalance":"$equity","totalWalletBalance":"$equity","availableBalance":"$equity","totalUnrealizedProfit":"0"}""")
                // Binance keeps about three months of income and refuses to look further back.
                call.path == "/fapi/v1/income" && call.params.getValue("startTime").toLong() < now - 90 * day ->
                    HttpResponse(400, """{"code":-4166,"msg":"Search window is restricted to recent 90 days only."}""")
                call.path == "/fapi/v1/income" && call.params["incomeType"] == "TRANSFER" ->
                    HttpResponse(
                        200,
                        transfers.filter { it.first >= call.params.getValue("startTime").toLong() }.withIndex().joinToString(",", "[", "]") { (i, t) ->
                            """{"symbol":"","asset":"USDT","income":"${t.second}","time":${t.first},"incomeType":"TRANSFER","tranId":$i}"""
                        },
                    )
                else -> null
            }
        }
    }

    private fun look(value: Double): AccountState {
        now += 60_000
        equity = value
        return runBlocking { sync.sync() }
    }

    private val input =
        GateInput("LINKUSDT", Side.LONG, 100.0, 98.0, 110.0, 99.0, Trend.UP, 0.5, null, 98.6, 1.0, 0.01)
    private val calm = AccountState(1_000.0, 1_000.0, 0, 0, null, 0, 0, emptySet())

    private fun gate(
        rules: RuleSet = RuleSet(),
        account: AccountState = calm,
        input: GateInput = this.input,
    ) = OrderGate.check(input, account, rules, GateMode.REAL, now)

    @Test fun `the four limits begin at one place`() {
        val start = RuleSet()
        assertEquals(listOf(5.0, 15.0, 2.0), listOf(start.h4DailyLossPct, start.h9DrawdownPct, start.r6RiskPct))
        assertEquals(10, start.leverageCeiling)
        assertEquals("the hard caps of before stand", 125, FuturesCaps.MAX_LEVERAGE)
    }

    @Test fun `each limit has a name, bounds and a place in the history`() {
        val names = mapOf("H4" to FuturesSetting.DAILY_LOSS, "H9" to FuturesSetting.DRAWDOWN, "MAX_LEVERAGE" to FuturesSetting.LEVERAGE_CEILING)
        for ((name, setting) in names) {
            assertEquals(setting, FuturesSetting.fromName(name))
            assertEquals(setting, FuturesSetting.fromHistory(setting.historyKey(), null))
            assertTrue(setting.validate("0").isFailure)
            assertTrue(setting.validate("126").isFailure)
            assertTrue(setting.validate("40").isSuccess)
        }
        assertTrue(FuturesReadModel.gateRules(RuleSet()).map { it.first }.containsAll(listOf("H4", "H9", "H10")))
    }

    @Test fun `the gate holds whatever is in force at that moment`() {
        val down = calm.copy(equity = 940.0, peakEquity = 1_100.0)
        assertEquals(listOf("H4"), gate(account = down).blocks.map { it.rule })
        assertTrue("a wider day opens it", gate(RuleSet(h4DailyLossPct = 8.0), down).go)
        assertEquals("a tighter total closes it", listOf("H9"), gate(RuleSet(h4DailyLossPct = 8.0, h9DrawdownPct = 14.0), down).blocks.map { it.rule })
        assertEquals("h9_drawdown", gate(RuleSet(h4DailyLossPct = 8.0, h9DrawdownPct = 14.0), down).blocks.single().code)
        val half = gate(RuleSet(r6RiskPct = 1.0)).sizing!!.risk
        assertEquals(half * 2, gate(RuleSet(r6RiskPct = 2.0)).sizing!!.risk, 0.05)
        val held = gate(RuleSet(leverage = 20, leverageCeiling = 4)).sizing!!
        assertEquals("the ceiling, not the wish", held.notional / 4, held.margin, 0.01)
        assertFalse("beyond the hard cap nothing is opened", gate(RuleSet(leverage = 126)).go)
    }

    @Test fun `the fall is measured from the highest point`() {
        look(1_000.0)
        look(1_200.0)
        val low = look(1_020.0)
        assertEquals(1_200.0, low.peakEquity!!, 0.0)
        assertEquals(15.0, low.fallenPct!!, 1e-9)
        now += 3 * day
        assertEquals("time does not move it", 1_200.0, look(1_020.0).peakEquity!!, 0.0)
        assertNull(calm.fallenPct)
    }

    @Test fun `a day that reached its limit stays closed until the limit is wider than that loss`() {
        look(1_000.0)
        runBlocking { sync.captureDayStart(userConfirmed = true) }
        rules = RuleSet()
        assertTrue(look(940.0).dailyLossBlocked)
        assertTrue("a recovery does not open the day again", look(980.0).dailyLossBlocked)
        rules = RuleSet(h4DailyLossPct = 7.0)
        assertFalse("the new value counts from now on", look(980.0).dailyLossBlocked)
        assertTrue(look(925.0).dailyLossBlocked)
        assertTrue("and it closes the day in the same way", look(980.0).dailyLossBlocked)
    }

    @Test fun `a withdrawal the exchange lists late is no fall`() {
        look(1_000.0)
        assertEquals(50.0, look(500.0).fallenPct!!, 1e-9)
        transfers += now - 30_000 to -500.0
        assertEquals(0.0, look(500.0).fallenPct!!, 1e-9)
    }

    @Test fun `money moved in or out is no gain and no loss`() {
        look(1_000.0)
        runBlocking { sync.captureDayStart(userConfirmed = true) }
        look(900.0)
        transfers += now + 30_000 to -450.0
        val out = look(450.0)
        assertEquals("still a tenth below the top", 500.0, out.peakEquity!!, 1e-9)
        assertEquals(550.0, out.dayStartEquity!!, 1e-9)
        transfers += now + 30_000 to 450.0
        val back = look(900.0)
        assertEquals(1_000.0, back.peakEquity!!, 1e-9)
        assertEquals(1_000.0, back.dayStartEquity!!, 1e-9)
    }

    @Test fun `a highest point older than the exchange's history does not stop the sync`() {
        look(1_000.0)
        now += 100 * day
        val low = look(900.0)
        assertEquals(1_000.0, low.peakEquity!!, 0.0)
        assertEquals(10.0, low.fallenPct!!, 1e-9)
        transfers += now + 30_000 to -450.0
        assertEquals("money moved now still counts", 10.0, look(450.0).fallenPct!!, 1e-9)
    }

    @Test fun `a small rise is not written, so an open screen does not chase its own reads`() {
        look(1_000.0)
        val version = store.changes.value
        look(1_000.5)
        assertEquals(version, store.changes.value)
    }

    @Test fun `the exchange's forced close must lie beyond the stop`() {
        // Isolated at ten times: forced out about 7.5 percent away.
        val isolated = RuleSet(leverage = 10, marginMode = "isolated", r8bMinRr = 0.0)
        assertTrue(gate(isolated).go)
        val wide = input.copy(stop = 94.0, tp = 130.0, invalidation = 95.0)
        val near = gate(isolated, input = wide)
        assertEquals(near.blocks.toString(), listOf("H10"), near.blocks.map { it.rule })
        assertEquals("h10_forced", near.blocks.single().code)
        assertTrue("less leverage makes room", gate(isolated.copy(leverage = 5), input = wide).go)
        assertTrue("cross margin stands on the whole account", gate(RuleSet(leverage = 10, r8bMinRr = 0.0), input = wide).go)
    }
}
