package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OrderGateTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()
    private val linkShort =
        GateInput(
            symbol = "LINKUSDT",
            side = Side.SHORT,
            entry = 10.36,
            stop = 10.50,
            tp = 9.95,
            invalidation = null,
            trend4h = Trend.DOWN,
            atr1h = 0.115,
            atr3d = null,
            wick = 10.447,
            btc24hPct = 1.0,
            qtyStep = 0.01,
        )
    private val linkLong =
        linkShort.copy(
            side = Side.LONG,
            stop = 10.20,
            tp = 11.10,
            trend4h = Trend.UP,
            wick = 10.23,
        )
    private val fresh = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
    private val lev10 = RuleSet(leverage = 10, r8bMinRr = 2.4)

    private fun check(
        input: GateInput = linkShort,
        account: AccountState = fresh,
        rules: RuleSet = lev10,
        mode: GateMode = GateMode.REAL,
        learned: List<Finding> = emptyList(),
    ) = OrderGate.check(input, account, rules, mode, now, learned)

    @Test fun `verify js gate case is GO`() {
        val result = check()
        assertTrue(result.blocks.toString(), result.go)
        assertEquals(2.41, result.sizing!!.qty, 1e-9)
    }

    @Test fun `verify js gate case with tp 10_14 is blocked by R8b`() {
        val result = check(input = linkShort.copy(tp = 10.14))
        assertFalse(result.go)
        assertEquals(listOf("R8b"), result.blocks.map { it.rule })
    }

    @Test fun `size js band - stop 10_40 inside the wick is R7a`() {
        val result = check(input = linkShort.copy(stop = 10.40))
        assertFalse(result.go)
        assertTrue(result.blocks.any { it.rule == "R7a" })
    }

    @Test fun `R1 long blocked when btc negative`() {
        val result = check(input = linkLong.copy(btc24hPct = -0.01))
        assertFalse(result.go)
        assertEquals(listOf("R1"), result.blocks.map { it.rule })
    }

    @Test fun `R1 missing btc blocks`() {
        val result = check(input = linkShort.copy(btc24hPct = null))
        assertFalse(result.go)
        assertEquals(listOf("R1"), result.blocks.map { it.rule })
    }

    @Test fun `R1 trend mismatch blocks`() {
        val result = check(input = linkShort.copy(trend4h = Trend.UP))
        assertFalse(result.go)
        assertEquals(listOf("R1"), result.blocks.map { it.rule })
    }

    @Test fun `R1 missing trend blocks`() {
        val result = check(input = linkShort.copy(trend4h = null))
        assertFalse(result.go)
        assertEquals(listOf("R1"), result.blocks.map { it.rule })
    }

    @Test fun `R1 uses the configurable minimum for long`() {
        val result = check(input = linkLong, rules = lev10.copy(r1BtcMinPct = 2.0))
        assertFalse(result.go)
        assertEquals(listOf("R1"), result.blocks.map { it.rule })
    }

    @Test fun `R2 stop inside invalidation buffer blocks`() {
        val result = check(input = linkShort.copy(invalidation = 10.45))
        assertFalse(result.go)
        assertEquals(listOf("R2"), result.blocks.map { it.rule })
    }

    @Test fun `R2 missing invalidation warns without blocking`() {
        val result = check()
        assertTrue(result.go)
        assertTrue(result.warnings.any { it.rule == "R2" })
    }

    @Test fun `R4 tp beyond 3d atr blocks`() {
        val result = check(input = linkShort.copy(tp = 9.0, atr3d = 0.5))
        assertFalse(result.go)
        assertEquals(listOf("R4"), result.blocks.map { it.rule })
    }

    @Test fun `R5 pause blocks in REAL not in PAPER`() {
        val paused = fresh.copy(consecutiveLosses = 2, pauseUntil = now + 1_000)
        assertFalse(check(account = paused).go)
        assertTrue(check(account = paused, mode = GateMode.PAPER).go)
    }

    @Test fun `R7b stop narrower than atr blocks`() {
        val result = check(input = linkShort.copy(stop = 10.37, wick = 10.0))
        assertFalse(result.go)
        assertEquals(listOf("R7b"), result.blocks.map { it.rule })
    }

    @Test fun `R8a second trade of the day blocks`() {
        val result = check(account = fresh.copy(tradesToday = 1))
        assertFalse(result.go)
        assertEquals(listOf("R8a"), result.blocks.map { it.rule })
    }

    @Test fun `H1 open position blocks`() {
        val result = check(account = fresh.copy(openPositions = 1))
        assertFalse(result.go)
        assertEquals(listOf("H1"), result.blocks.map { it.rule })
    }

    private val three = lev10.copy(h1OpenPositions = 3)
    private val busy = AccountState(100.0, 100.0, 0, 0, null, 2, 0, emptySet(), openSymbols = setOf("BTCUSDT", "ETHUSDT"))

    @Test fun `H1 lets positions open up to the set number`() {
        assertTrue(check(account = busy, rules = three).go)
        val full = check(account = busy.copy(openPositions = 3), rules = three)
        assertEquals(listOf("h1_full" to listOf("3", "3")), full.blocks.map { it.code to it.args })
    }

    /** One-way mode nets orders of one symbol: a second entry would add to or eat the position that is open. */
    @Test fun `H1 never opens a second trade on a symbol that is already held`() {
        val held = check(account = busy.copy(openSymbols = setOf("LINKUSDT")), rules = three)
        assertEquals(listOf("h1_symbol"), held.blocks.map { it.code })
    }

    @Test fun `the open positions leave less margin for the next one`() {
        val free = check(account = busy, rules = three.copy(h3MarginPct = 30.0)).sizing!!
        val shared = check(account = busy.copy(usedMargin = 20.0), rules = three.copy(h3MarginPct = 30.0))
        assertTrue(shared.blocks.toString(), shared.go)
        assertTrue(free.margin > 10.0)
        assertTrue(shared.sizing!!.margin <= 10.0)
        val none = check(account = busy.copy(usedMargin = 30.0), rules = three.copy(h3MarginPct = 30.0))
        assertEquals(listOf("h3_used"), none.blocks.map { it.code })
    }

    /** If every stop is hit on the same day the loss still stays inside the daily limit. */
    @Test fun `open risk is taken from the daily loss allowance`() {
        val rules = three.copy(h4DailyLossPct = 10.0, r6RiskPct = 2.0)
        val shared = check(account = busy.copy(openRisk = 9.0), rules = rules)
        assertTrue(shared.blocks.toString(), shared.go)
        assertTrue("risk ${shared.sizing!!.risk}", shared.sizing!!.risk + 9.0 <= 10.0 + 1e-9)
        val none = check(account = busy.copy(openRisk = 10.0), rules = rules)
        assertEquals(listOf("h4_open_risk"), none.blocks.map { it.code })
    }

    @Test fun `H2 stopless exchange position blocks every real proposal`() {
        val result = check(account = fresh.copy(stoplessPositions = 1))
        assertFalse(result.go)
        assertEquals(listOf("H2"), result.blocks.map { it.rule })
    }

    @Test fun `H3 margin cap keeps the default leverage setup GO`() {
        val result = check(rules = RuleSet(leverage = 5, h3MarginPct = 20.0, r8bMinRr = 2.4))
        assertTrue(result.blocks.toString(), result.go)
        assertTrue(result.sizing!!.notional <= 19.4 * 5 * 0.20 + 1e-9)
    }

    @Test fun `H4 daily loss at the limit blocks`() {
        val result = check(account = fresh.copy(equity = 18.4))
        assertFalse(result.go)
        assertEquals(listOf("H4"), result.blocks.map { it.rule })
    }

    @Test fun `H5 notional under 5 blocks`() {
        val result = check(account = fresh.copy(equity = 0.5, dayStartEquity = 0.5))
        assertFalse(result.go)
        assertEquals(listOf("H5"), result.blocks.map { it.rule })
    }

    @Test fun `H4 daily loss latch blocks after equity recovers`() {
        val account = fresh.copy(equity = 19.4, dailyLossBlocked = true)
        val result = check(account = account)
        assertFalse(result.go)
        assertEquals(listOf("H4"), result.blocks.map { it.rule })
    }

    @Test fun `H4 missing day baseline fails closed`() {
        val result = check(account = fresh.copy(dayStartEquity = null))
        assertFalse(result.go)
        assertEquals(listOf("H4"), result.blocks.map { it.rule })
    }

    @Test fun `price levels must match the exchange tick size`() {
        val input = linkShort.copy(stop = 10.501, tickSize = 0.01)
        val result = check(input = input)
        assertFalse(result.go)
        assertTrue(result.blocks.any { it.rule == "PRICE" })
    }

    @Test fun `exchange minimum notional is enforced`() {
        val input = linkShort.copy(minNotional = 30.0)
        val result = check(input = input)
        assertFalse(result.go)
        assertTrue(result.blocks.any { it.rule == "H5" })
    }

    @Test fun `invalid persisted rule configuration blocks`() {
        val invalid =
            listOf(
                lev10.copy(leverage = 126),
                lev10.copy(r5PauseHours = 0),
                lev10.copy(r9BreakevenRoi = Double.NaN),
                lev10.copy(r9PartialRoi = -1.0),
                lev10.copy(marginMode = "unknown"),
            )
        invalid.forEach { rules ->
            val result = check(rules = rules)
            assertFalse(result.go)
            assertEquals(listOf("RULE"), result.blocks.map { it.rule })
        }
    }

    @Test fun `H6 same symbol same day blocks`() {
        val result = check(account = fresh.copy(symbolsTradedToday = setOf("LINKUSDT")))
        assertFalse(result.go)
        assertEquals(listOf("H6"), result.blocks.map { it.rule })
    }

    @Test fun `wrong level order blocks`() {
        val result = check(input = linkShort.copy(stop = 10.20))
        assertFalse(result.go)
        assertEquals(listOf("LEVEL"), result.blocks.map { it.rule })
    }

    @Test fun `missingIndicatorDataBlocks`() {
        val result = check(input = linkShort.copy(atr1h = null, wick = null, trend4h = null))
        assertFalse(result.go)
        assertEquals(setOf("R1", "R7a", "R7b"), result.blocks.map { it.rule }.toSet())
    }

    @Test fun `learned block findings only add blocks`() {
        val result = check(learned = listOf(Finding("L1", "learned restriction")))
        assertFalse(result.go)
        assertEquals(listOf("L1"), result.blocks.map { it.rule })
        assertTrue(result.oks.isNotEmpty())
    }

    @Test fun `countOnly is true only for count rules`() {
        val blockedByCounts =
            fresh.copy(
                equity = 5.07,
                tradesToday = 1,
                consecutiveLosses = 2,
                pauseUntil = now + 1_000,
                openPositions = 1,
                stoplessPositions = 1,
                symbolsTradedToday = setOf("LINKUSDT"),
            )
        assertTrue(check(account = blockedByCounts).countOnly)
        assertFalse(check(input = linkShort.copy(btc24hPct = null), account = blockedByCounts).countOnly)
        assertFalse(check(learned = listOf(Finding("L1", "learned restriction"))).countOnly)
        assertFalse(check().countOnly)
    }

    @Test fun `PAPER skips every account count and exchange-position rule`() {
        val blockedByCounts =
            fresh.copy(
                equity = 5.07,
                tradesToday = 1,
                consecutiveLosses = 2,
                pauseUntil = now + 1_000,
                openPositions = 1,
                stoplessPositions = 1,
                symbolsTradedToday = setOf("LINKUSDT"),
            )
        assertTrue(check(account = blockedByCounts, mode = GateMode.PAPER).go)
    }

    // Orion report 2026-12-05 C1, user decision 2026-12-05: on the virtual (paper) layer the R rules warn instead of
    // blocking, so a setup the rules would refuse can still be tried with no money at stake. REAL is unchanged.
    @Test fun `paper mode turns R rule blocks into warnings`() {
        val input = linkShort.copy(stop = 10.40, tp = 10.14)
        val real = check(input = input)
        assertFalse(real.go)
        assertTrue(real.blocks.any { it.rule == "R7a" })
        val paper = check(input = input, mode = GateMode.PAPER)
        assertTrue(paper.blocks.toString(), paper.go)
        assertTrue(paper.warnings.any { it.rule == "R7a" && it.text.startsWith("paper, not blocking: ") })
        assertTrue(paper.warnings.none { it.rule == "R7a" && !it.text.startsWith("paper") } && paper.blocks.isEmpty())
    }

    @Test fun `paper mode still blocks invalid levels, hard rules and learned rules`() {
        assertFalse(check(input = linkShort.copy(stop = 9.0), mode = GateMode.PAPER).go)
        val learned = listOf(Finding("RSI-75", "RSI above 75 long"))
        assertEquals(listOf("RSI-75"), check(learned = learned, mode = GateMode.PAPER).blocks.map { it.rule })
        val noEquity = fresh.copy(equity = null)
        assertTrue(check(account = noEquity, mode = GateMode.PAPER).blocks.any { it.rule == "ACCOUNT" })
    }
}
