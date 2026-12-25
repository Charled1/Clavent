package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** ADR-0103: a virtual trade, the lab and the comparison with real trades follow one rule, and open trades count as one risk. */
class OneFillRuleTest {
    private val hour = Timeframe.H1.millis
    private val fee = 0.001

    private fun virtual(
        side: Side,
        stop: Double,
        target: Double,
    ) = Position("p", Kind.PAPER, null, "ETHUSDT", side, 100.0, 1.0, stop, target, hour, hour - 1)

    private fun trade(
        side: Side,
        stop: Double,
        target: Double,
    ) = StrategyTrade("S", "ETHUSDT", side, hour, 100.0, stop, target, 0.0)

    /** The lab follows [trade] over the same candles. */
    private fun lab(
        trade: StrategyTrade,
        rows: List<Candle>,
        rates: FundingRates? = null,
    ): StrategyTrade {
        val bars = Bars("ETHUSDT", rows, Timeframe.H1, rates?.let { { it } })
        val plan = StrategyPlan(Timeframe.H1, long = "close > 0", stopAtr = 1.0, targetR = 2.0, maxBars = 500)
        return StrategySimulator.run("S", plan, bars, Signals(null, null), fee, held = trade).first()
    }

    @Test fun `a gap costs a virtual trade what it costs in the lab`() {
        val rows = listOf(Candle(hour, 100.0, 101.0, 99.0, 100.0, 1.0), Candle(2 * hour, 90.0, 91.0, 89.0, 90.0, 1.0))
        val closed = PaperEngine.advance(virtual(Side.LONG, 98.0, 110.0), rows, fee)
        assertEquals(ExitReason.STOP, closed.exitReason)
        assertEquals("sold at the open, not at the stop it jumped over", 90.0 * (1 - PaperEngine.SLIPPAGE), closed.exit!!, 1e-9)
        assertEquals(90.0, lab(trade(Side.LONG, 98.0, 110.0), rows).exit!!, 1e-9)
    }

    @Test fun `both end every random walk at the same price for the same reason`() {
        val random = Random(20261223)
        var ended = 0
        repeat(400) {
            var last = 100.0
            val rows =
                List(60) { i ->
                    val open = last * (1 + (random.nextDouble() - 0.5) * 0.02)
                    val close = open * (1 + (random.nextDouble() - 0.5) * 0.02)
                    last = close
                    Candle((i + 1) * hour, open, maxOf(open, close) * (1 + random.nextDouble() * 0.005), minOf(open, close) * (1 - random.nextDouble() * 0.005), close, 1.0)
                }
            val side = if (it % 2 == 0) Side.LONG else Side.SHORT
            val away = if (side == Side.LONG) 1 else -1
            val stop = 100.0 - away * 3.0
            val target = 100.0 + away * 4.0
            val paper = PaperEngine.advance(virtual(side, stop, target), rows, fee)
            val lab = lab(trade(side, stop, target), rows)
            assertEquals(paper.closedAt == null, lab.exitAt == null)
            if (paper.closedAt != null) {
                ended++
                assertEquals(paper.exitReason == ExitReason.TP, lab.reason == StrategyExit.TARGET)
                assertEquals(paper.exit!!, lab.exit!! * (1 - away * PaperEngine.SLIPPAGE), 1e-9)
            }
        }
        assertTrue("the walks must really end: $ended", ended > 200)
    }

    @Test fun `real funding is paid and received in the lab, the usual one where it is unknown`() {
        val rows = List(30) { Candle((it + 1) * hour, 100.0, 101.0, 99.0, 100.0, 1.0) } + Candle(31 * hour, 100.0, 120.0, 99.5, 119.0, 1.0)
        val rates = FundingRates(0, 100 * hour, listOf(8 * hour to 0.001, 16 * hour to 0.002, 24 * hour to -0.0005, 90 * hour to 0.5))
        val none = FundingRates(0, 100 * hour, emptyList())
        val long = trade(Side.LONG, 90.0, 110.0)
        val free = lab(long, rows, none).r
        assertEquals("0.25% of 100 over a risk of 10", 0.025, free - lab(long, rows, rates).r, 1e-9)
        assertTrue("the usual funding when nothing is known", free > lab(long, rows).r)
        val fall = rows.dropLast(1) + Candle(31 * hour, 100.0, 100.5, 80.0, 81.0, 1.0)
        val short = trade(Side.SHORT, 110.0, 90.0)
        assertEquals("a short is paid the same", -0.025, lab(short, fall, none).r - lab(short, fall, rates).r, 1e-9)
    }

    @Test fun `a virtual trade is charged each payment once on the size it held`() {
        val rates = FundingRates(0, 100 * hour, listOf(8 * hour to 0.001, 16 * hour to 0.002))
        val start = PaperEngine.funded(virtual(Side.LONG, 90.0, 110.0))
        val first = PaperEngine.fund(start, start, rates, 9 * hour)
        assertEquals(-0.1, first.fundingNet, 1e-9)
        assertEquals("a second look within the hour adds nothing", first.fundingNet, PaperEngine.fund(first, first, rates, 10 * hour).fundingNet, 1e-9)
        val rows = listOf(Candle(20 * hour, 100.0, 111.0, 99.0, 110.0, 1.0))
        val closed = PaperEngine.advance(first, rows, fee)
        val charged = PaperEngine.fund(first, closed, rates, 21 * hour)
        assertEquals(-0.3, charged.fundingNet, 1e-9)
        val plain = PaperEngine.advance(virtual(Side.LONG, 90.0, 110.0), rows, fee)
        assertEquals(plain.pnl!! - 0.3, charged.pnl!!, 1e-9)
        assertEquals(plain.r!! - 0.03, charged.r!!, 1e-9)
    }

    @Test fun `past payments are asked page by page and once`() {
        var now = 3_000 * hour + 1
        val asked = mutableListOf<Long>()
        val history =
            FundingHistory({ _, from ->
                asked += from
                (0..now / hour).map { it * hour to 0.0001 }.filter { it.first >= from }.take(FundingHistory.PAGE)
            }) { now }
        val rates = history.load("ETHUSDT", hour)!!
        assertEquals(4, asked.size)
        assertEquals(0.2999, rates.paid(Side.LONG, hour, 3_000 * hour)!!, 1e-9)
        assertNotNull(history.load("ETHUSDT", 5 * hour))
        assertEquals("the same hour costs no request", 4, asked.size)
        now += hour
        history.load("ETHUSDT", 5 * hour)
        assertEquals("only what is new", 5, asked.size)
        val broken = FundingHistory({ _, _ -> throw BinanceError.BadData() }) { now }
        assertNull(broken.load("ETHUSDT", 0))
    }

    @Test fun `a signal that never filled counts in the difference to the simulation`() {
        val won = StrategyTrade("S", "ABC", Side.LONG, hour, 100.0, 99.0, 102.0, 1.8, 2 * hour, 102.0, StrategyExit.TARGET)
        val ranAway = won.copy(entryAt = 5 * hour, exitAt = 6 * hour)

        fun proposal(
            id: String,
            trade: StrategyTrade,
            status: ProposalStatus,
        ) = Proposal(
            id, Source.SCAN, "ABC", Side.LONG, 100.0, 99.0, 102.0, 99.0, "s", "", emptyList(), emptyMap(), emptyList(), trade.entryAt,
            trade.entryAt + hour, GateResult(true, emptyList(), emptyList(), emptyList(), null), status,
            contextId = "A", strategyId = "S", signalId = trade.id, pendingUntil = trade.entryAt + hour,
        )
        val real =
            Position("a", Kind.REAL, "p", "ABC", Side.LONG, 100.0, 1.0, 99.0, 102.0, hour, hour, closedAt = 2 * hour, pnl = 1.8, r = 1.8, contextId = "A")
        val offers = listOf(proposal("p", won, ProposalStatus.APPROVED), proposal("q", ranAway, ProposalStatus.EXPIRED))
        val gap = ExecutionLab.gap(listOf(won, ranAway), listOf(real), offers, "A")!!
        assertEquals(1, gap.pairs)
        assertEquals("the pairs alone look perfect", 0.0, gap.differenceR, 1e-9)
        assertEquals(1, gap.unfilled)
        assertEquals(1.8, gap.unfilledSimulatedAvgR!!, 1e-9)
        assertEquals("the missed winner is half of the signals", -0.9, gap.differencePerSignalR, 1e-9)
        assertNull("another account's order says nothing", ExecutionLab.gap(listOf(ranAway), emptyList(), offers, "B"))
    }

    private val input = GateInput("LINKUSDT", Side.LONG, 100.0, 98.0, 110.0, 99.0, Trend.UP, 0.5, null, 98.6, 1.0, 0.001)

    /** Without [AccountState.openRisk], so only the shared budget and not the daily room (H4) makes a trade smaller. */
    private fun account(vararg bets: OpenBet) = AccountState(1_000.0, 1_000.0, 0, 0, null, bets.size, 0, emptySet(), openBets = bets.toList())

    private fun check(
        account: AccountState,
        together: Map<String, Double> = emptyMap(),
        mode: GateMode = GateMode.REAL,
    ) = OrderGate.check(input.copy(together = together), account, RuleSet(leverage = 10, r6RiskPct = 1.0, h1OpenPositions = 5), mode, 0)

    @Test fun `trades that move together share one budget`() {
        val alone = check(account()).sizing!!.risk
        assertEquals(10.0, alone, 0.1)
        assertEquals("one trade more fits", alone, check(account(OpenBet("ETHUSDT", Side.LONG, 10.0)), mapOf("ETHUSDT" to 0.9)).sizing!!.risk, 0.1)
        val smaller = check(account(OpenBet("ETHUSDT", Side.LONG, 15.0)), mapOf("ETHUSDT" to 1.0))
        assertTrue(smaller.go)
        assertEquals("only the rest of the budget", 5.0, smaller.sizing!!.risk, 0.1)
        val full = check(account(OpenBet("ETHUSDT", Side.LONG, 10.0), OpenBet("SOLUSDT", Side.LONG, 10.0)))
        assertEquals("unknown moves count as the same", listOf("h11_same_bet"), full.blocks.map { it.code })
        assertTrue(check(account(OpenBet("ETHUSDT", Side.LONG, 10.0), OpenBet("SOLUSDT", Side.LONG, 10.0)), mode = GateMode.PAPER).go)
    }

    @Test fun `a trade that moves on its own or against the others is not made smaller`() {
        val bets = account(OpenBet("ETHUSDT", Side.LONG, 10.0), OpenBet("SOLUSDT", Side.SHORT, 10.0))
        assertEquals(10.0, check(bets, mapOf("ETHUSDT" to 0.0, "SOLUSDT" to 0.9)).sizing!!.risk, 0.1)
        assertEquals("a short on a coin that moves the other way is the same bet", 9.0, SameBet.shared("LINKUSDT", Side.LONG, listOf(OpenBet("X", Side.SHORT, 10.0)), mapOf("X" to -0.9)), 1e-9)
    }

    @Test fun `the exchange's candles say how two coins move`() {
        val closes = List(100) { 100.0 + (it * 7 % 13) }
        val exchange = FakeExchange { 1_700_000_000_000L }
        exchange.closes = closes
        val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { null }, { 1_700_000_000_000L })
        assertEquals(1.0, SameBet.together(client, "LINKUSDT", listOf("ethusdt", "LINKUSDT")).getValue("ETHUSDT"), 1e-6)
        exchange.before = { if (it.params["symbol"] == "ETHUSDT") HttpResponse(500, "{}") else null }
        assertTrue("unread candles leave the coin out", SameBet.together(client, "LINKUSDT", listOf("ETHUSDT")).isEmpty())
    }

    @Test fun `the open bets of the account carry what each still loses`() =
        runBlocking {
            val now = 1_700_000_000_000L
            val exchange = FakeExchange { now }
            exchange.open(Side.LONG, 2.0, 95.0, 120.0)
            val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
            val state = AccountSync(client, InMemoryFuturesStore(), { RuleSet() }) { now }.sync()
            val bet = state.openBets.single()
            assertEquals("LINKUSDT", bet.symbol)
            assertTrue("five a coin and costs", bet.risk in 10.0..10.6)
            assertEquals(state.openRisk, bet.risk, 1e-9)
        }
}
