package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0103: ten units of risk are ten units lost, and the gate counts what the plan really keeps. */
class PlannedRiskTest {
    private val now = 1_700_000_000_000L
    private val rules = RuleSet(leverage = 10)
    private val plan = PositionPlan(0.4, 0.7, 0.4, 1.5, 4, 1440)
    private val account = AccountState(1_000.0, 1_000.0, 0, 0, null, 0, 0, emptySet())

    private fun input(
        stop: Double = 99.4,
        tp: Double = 103.0,
        plan: PositionPlan? = this.plan,
        expected: Expectation? = null,
    ) = GateInput("LINKUSDT", Side.LONG, 100.0, stop, tp, null, Trend.UP, 0.3, null, 99.7, 1.0, 0.001, plan = plan, expected = expected)

    @Test fun `a stopped trade loses the budget and not more`() {
        for (stop in listOf(99.4, 97.0)) {
            val size = Sizing.compute(100.0, stop, 110.0, 1_000.0, rules, 0.001)
            val lost = -PaperEngine.simulate(100.0, stop, size.qty, Side.LONG, rules.feeRoundTrip).pnl
            assertEquals(20.0, lost, 0.15)
            assertTrue(lost <= 20.0 + 1e-9)
            assertEquals(lost, size.risk, 1e-9)
        }
    }

    @Test fun `the reward is what the plan keeps on the way`() {
        val whole = Sizing.compute(100.0, 99.4, 103.0, 1_000.0, rules, 0.001)
        val planned = Sizing.compute(100.0, 99.4, 103.0, 1_000.0, rules, 0.001, plan)
        assertEquals("the size does not depend on the plan", whole.qty, planned.qty, 0.0)
        // 40% sold at 40%, 24% at 70%, 36% at the target: 0.688 of the way, minus costs and a day of funding.
        val kept = (0.4 * 0.4 + 0.24 * 0.7 + 0.36) * 3.0
        assertEquals(0.688 * 3.0, kept, 1e-9)
        assertTrue(planned.reward / planned.qty in kept - 0.25..kept - 0.2)
        assertTrue(planned.netRr < whole.netRr * 0.7)
    }

    @Test fun `a plan that sells almost everything early no longer passes on its far target`() {
        assertTrue(OrderGate.check(input(), account, rules, now = now).go)
        val early = plan.copy(first = 0.1, second = 0.2, trim = 0.8)
        assertEquals(listOf("R8b"), OrderGate.check(input(plan = early), account, rules, now = now).blocks.map { it.rule })
    }

    @Test fun `only a setup whose whole range loses is refused, and only for real money`() {
        assertNull(Expectation.of(List(9) { -1.0 }))
        val few = Expectation.of(List(12) { if (it % 3 == 0) 1.5 else -1.15 })!!
        assertTrue("twelve trades prove nothing", few.low < 0 && few.high > 0)
        assertTrue(OrderGate.check(input(expected = few), account, rules, now = now).go)
        val bad = Expectation.of(List(60) { if (it % 6 == 0) 1.5 else -1.15 })!!
        assertTrue(bad.loses)
        assertEquals(listOf("r8c_loses"), OrderGate.check(input(expected = bad), account, rules, now = now).blocks.map { it.code })
        assertTrue(OrderGate.check(input(expected = bad), account, rules, GateMode.PAPER, now).go)
    }

    @Test fun `the range is the one of the textbook`() {
        val e = Expectation.of(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0))!!
        assertEquals(5.5, e.avgR, 1e-9)
        assertEquals("t(9) = 2.262 times 0.957", 5.5 - 2.262 * 0.9574, e.low, 0.02)
    }

    private fun closed(
        n: Int,
        r: Double,
    ) = Position(
        "real-$n", Kind.REAL, null, "C${n}USDT", Side.LONG, 100.0, 1.0, 99.0, 103.0, now - 7_200_000, 0L,
        closedAt = now - 3_600_000 + n, pnl = r, r = r, contextId = "", initialRisk = 1.0,
    )

    @Test fun `out at the entry for a few cents is no loss, and no end of a streak`() =
        runBlocking {
            val exchange = FakeExchange { now }
            val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
            val store = InMemoryFuturesStore()
            val context = client.contextId()

            suspend fun losses(vararg rs: Double): AccountState {
                rs.forEachIndexed { i, r -> store.savePosition(closed(i, r).copy(contextId = context)) }
                return AccountSync(client, store, { rules }) { now }.sync()
            }
            assertEquals(0, losses(-0.05, -0.1).consecutiveLosses)
            val streak = losses(-1.15, -0.05, -1.0)
            assertEquals(2, streak.consecutiveLosses)
            assertFalse(streak.pauseUntil == null)
        }
}
