package dev.clavent.futures

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The app runs a real position by the plan its proposal carried, against an exchange that answers like Binance (ADR-0088). */
class PlannedPositionTest {
    private val minute = 60_000L
    private val hour = Timeframe.H1.millis
    private var now = 1_700_000_000_000L / hour * hour + 10 * minute
    private val rules = RuleSet(leverage = 10)
    private val plan =
        PositionPlan(
            first = 0.3,
            second = 0.6,
            trim = 0.5,
            trailAtr = 1.5,
            weakCloses = 2,
            holdMinutes = 48 * 60,
            fundingBps8h = 1.0,
        )
    private val exchange = FakeExchange { now }
    private val client =
        BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
    private val store = InMemoryFuturesStore()
    private val sync = AccountSync(client, store, { rules }) { now }
    private val events = mutableListOf<OrderEvent>()
    private var autonomous = false
    private val stopping = CountDownLatch(1)
    private val executor =
        OrderExecutor(
            client, store, { rules }, { sync.sync(it) }, { error("no entry here") }, {}, { events += it },
            latchEmergency = { stopping.countDown() }, autonomous = { autonomous },
        ) { now }

    private val position get() = store.positions(Kind.REAL).single()

    private fun open(
        side: Side = Side.LONG,
        qty: Double = 4.0,
        change: (Position) -> Position = { it },
    ) = runBlocking {
        val d = if (side == Side.LONG) 1 else -1
        exchange.open(side, qty, 100.0 - d * 5, 100.0 + d * 10)
        store.savePosition(
            change(
                Position(
                    "real-1", Kind.REAL, "p1", exchange.symbol, side, 100.0, qty, 100.0 - d * 5, 100.0 + d * 10, now, now,
                    originalQty = qty, initialRisk = qty * 5, contextId = client.contextId(), management = plan,
                ),
            ),
        )
    }

    private fun look(after: Long = 0) {
        now += after
        runBlocking { executor.managePositions() }
    }

    private fun act(step: PositionStep) = runBlocking { executor.act("real-1", step) }

    private fun sales() = exchange.sent.count { it.path == "/fapi/v1/order" }

    private fun planLines() = store.journal(100).filter { it.text.startsWith("plan ") }.map { it.text.substringAfter("plan ").substringBefore(' ') }

    /** The phone slept through the fill, and the account was read before the waiting entry was looked at. */
    @Test fun `an entry that filled before its window ended stays one trade and its loss counts`() =
        runBlocking {
            val created = now
            store.saveProposal(
                Proposal(
                    "p1", Source.SCAN, exchange.symbol, Side.LONG, 100.0, 95.0, 110.0, 96.0, "s", "r", emptyList(), emptyMap(), emptyList(),
                    created, created + minute, GateResult(true, emptyList(), emptyList(), emptyList(), null),
                    ProposalStatus.PENDING, client.contextId(), pendingUntil = created + hour, waitMinutes = 60,
                ),
            )
            exchange.amount = 4.0
            exchange.history["cp-p1"] = FakeExchange.Past(4.0, 100.0, "FILLED", created + 50 * minute)
            now = created + hour + minute
            assertEquals("the position holds the slot", 1, sync.sync().openPositions)
            now += 3_000
            executor.checkPending()
            assertEquals("one trade on the exchange is one trade here", listOf("p1"), store.positions(Kind.REAL).map { it.proposalId })
            assertEquals(1, store.journal(100).count { it.event == JournalEvent.ENTRY })
            assertEquals(95.0, exchange.stops.single().trigger, 0.0)

            now += hour
            exchange.trigger(95.0)
            now += minute
            assertEquals("the loss counts toward the pause after losses", 1, sync.sync().consecutiveLosses)
            assertNotNull(position.closedAt)
            assertTrue(position.pnl!! < 0.0)
        }

    @Test fun strategyOnlyClosesAtItsTimeLimit() {
        open { it.copy(management = null, maxHoldMs = hour) }
        exchange.price = 104.0
        look(hour - 1)
        assertEquals(0, sales())
        look(1)
        look()
        assertEquals(1, sales())
        assertEquals(ExitReason.TIME, position.exitReason)
    }

    @Test fun `the plan tightens the stop and sells a part without asking`() {
        open()
        exchange.price = 103.5
        look()
        assertEquals(2.0, exchange.amount, 0.0)
        val stop = exchange.stops.single()
        assertTrue("stop at ${stop.trigger}", stop.trigger > 100.0 && stop.trigger < 101.0 && stop.qty == null)
        assertEquals(110.0, exchange.targets.single().trigger, 0.0)
        assertEquals(2.0, position.qty, 0.0)
        assertEquals(1, position.planStep)
        assertEquals(stop.trigger, position.stop, 0.0)
        assertTrue(position.realizedPnl > 0.0)
        assertFalse("without a stop for a moment", exchange.unprotected)
        assertEquals(setOf("BREAKEVEN", "TP1"), planLines().toSet())
        assertTrue(store.openCards().isEmpty())
        assertTrue("steps stay quiet", events.isEmpty())
    }

    @Test fun `a whole trade takes both partial profits and trails the rest into its stop`() {
        open()
        exchange.price = 103.5
        look()
        exchange.price = 106.5
        look(minute)
        assertEquals(1.0, exchange.amount, 0.0)
        assertEquals(2, position.planStep)
        exchange.price = 109.0
        look(minute)
        assertEquals("1.5 x the hourly range of 2 behind the price", 106.0, exchange.stops.single().trigger, 0.0)
        exchange.price = 107.5
        look(minute)
        assertEquals("never back down", 106.0, exchange.stops.single().trigger, 0.0)
        exchange.price = 105.9
        exchange.trigger(105.95)
        look(minute)
        assertNotNull(position.closedAt)
        assertEquals("its own stop closed the rest", ExitReason.STOP, position.exitReason)
        assertEquals(position.pnl!! / 20.0, position.r!!, 1e-9)
        assertTrue(position.pnl!! > 2 * 3 + 6)
        assertFalse(exchange.unprotected)
    }

    @Test fun `a short position is run the same way`() {
        open(Side.SHORT)
        exchange.price = 96.5
        look()
        assertEquals(-2.0, exchange.amount, 0.0)
        val stop = exchange.stops.single().trigger
        assertTrue("stop at $stop", stop < 100.0 && stop > 99.0)
        assertFalse(exchange.unprotected)
    }

    @Test fun `a look with nothing to do asks only for the candles`() {
        open()
        look()
        exchange.calls.clear()
        look(minute)
        assertEquals(listOf("/fapi/v1/klines"), exchange.calls.map { it.path })
        exchange.calls.clear()
        look(10 * minute)
        assertTrue("compared with the exchange every ten minutes", exchange.calls.any { it.path == "/fapi/v3/positionRisk" })
        assertTrue(exchange.sent.isEmpty())
    }

    @Test fun `a sale whose answer is lost is not repeated`() {
        open()
        exchange.price = 103.5
        exchange.after = { if (it.path == "/fapi/v1/order") throw IOException("lost") }
        look()
        assertEquals(2.0, exchange.amount, 0.0)
        exchange.after = {}
        look(minute)
        look(minute)
        assertEquals("sold once", 2.0, exchange.amount, 0.0)
        assertEquals(2.0, position.qty, 0.0)
        assertEquals(1, position.planStep)
        assertNull(position.planFailure)
        assertEquals(1, planLines().count { it == "TP1" })
    }

    @Test fun `a lost sale counts at once even when its income is late`() {
        open()
        exchange.price = 103.5
        exchange.after = { if (it.path == "/fapi/v1/order") throw IOException("lost") }
        look()
        exchange.after = {}
        exchange.before = { if (it.path == "/fapi/v1/income") HttpResponse(200, "[]") else null }
        exchange.price = 106.5
        look(minute)
        assertEquals("the second part goes out on the same look", 1.0, exchange.amount, 0.0)
        assertEquals(1.0, position.qty, 0.0)
        assertNull(position.planFailure)
    }

    @Test fun `a sale that never arrived is made on the next look`() {
        open()
        exchange.price = 103.5
        exchange.before = { if (it.path == "/fapi/v1/order" && it.method == "POST") throw IOException("offline") else null }
        look()
        assertEquals(4.0, exchange.amount, 0.0)
        assertTrue("nothing is claimed before the exchange says so", "TP1" !in planLines())
        exchange.before = { null }
        look(minute / 2)
        assertEquals("too early to tell", 4.0, exchange.amount, 0.0)
        look(minute / 2)
        assertEquals(2.0, exchange.amount, 0.0)
        assertEquals(1, position.planStep)
        assertEquals(1, planLines().count { it == "TP1" })
    }

    @Test fun `a lost answer to an exit keeps the reason`() {
        open()
        exchange.after = { if (it.path == "/fapi/v1/order") throw IOException("lost") }
        look(plan.holdMinutes * minute)
        exchange.after = {}
        exchange.before = { if (it.path == "/fapi/v1/income") HttpResponse(200, "[]") else null }
        look(minute)
        assertNull("its result is not known yet", position.closedAt)
        assertNull(position.planFailure)
        exchange.before = { null }
        look(minute)
        assertEquals(ExitReason.TIME, position.exitReason)
        assertEquals(1, sales())
    }

    @Test fun `a refused stop does not hold back an exit and a refused exit is repeated`() {
        open()
        exchange.price = 103.5
        exchange.before = { if (it.method == "POST") FakeExchange.refused(-4045, "Reach max stop order limit.") else null }
        look((plan.holdMinutes - 1) * minute)
        assertNotNull(position.planFailure)
        look(minute)
        assertEquals("the time is up and the exchange refuses", 1, sales())
        exchange.before = { null }
        look(minute)
        assertEquals(ExitReason.TIME, position.exitReason)
    }

    @Test fun `a partly filled entry follows its plan once its size is known`() {
        open { it.copy(qty = 2.5, originalQty = 2.5, initialRisk = null, reconciliationUnknown = true) }
        store.saveProposal(proposal(ProposalStatus.PENDING).copy(management = plan))
        exchange.before = { if (it.path == "/fapi/v1/order" && it.method == "GET") throw IOException("offline") else null }
        exchange.orders.removeAll { it.type == "STOP_MARKET" }
        runBlocking { executor.checkPending() }
        assertEquals("the stop does not wait for the size", 95.0, exchange.stops.single().trigger, 0.0)
        assertEquals("it is asked again", ProposalStatus.PENDING, store.proposal("p1")!!.status)
        exchange.before = { null }
        exchange.history["cp-p1"] = FakeExchange.Past(4.0, 100.0, "CANCELED")
        runBlocking { executor.checkPending() }
        assertEquals(ProposalStatus.APPROVED, store.proposal("p1")!!.status)
        assertEquals(4.0, position.qty, 0.0)
        assertEquals(20.0, position.initialRisk!!, 0.0)
        exchange.price = 103.5
        look()
        assertEquals(2.0, exchange.amount, 0.0)
    }

    @Test fun `a refused sale is shown and tried again later`() {
        open()
        exchange.price = 103.5
        exchange.before = { if (it.path == "/fapi/v1/order") FakeExchange.refused(-4061, "refused") else null }
        look()
        assertEquals("not counted as taken", 0, position.planStep)
        assertTrue(position.planFailure, position.planFailure!!.contains("-4061"))
        exchange.before = { null }
        val asked = sales()
        look(minute)
        assertEquals("not every minute", asked, sales())
        look(10 * minute)
        assertEquals(2.0, exchange.amount, 0.0)
        assertEquals(1, position.planStep)
        assertNull(position.planFailure)
    }

    @Test fun `a part below the exchange step is skipped for good`() {
        exchange.step = "1"
        open(qty = 1.0)
        exchange.price = 103.5
        look()
        look(minute)
        assertEquals(0, sales())
        assertEquals(1, position.planStep)
        assertEquals(1.0, exchange.amount, 0.0)
        exchange.price = 109.0
        look(minute)
        assertEquals("the rest still trails", 106.0, exchange.stops.single().trigger, 0.0)
    }

    @Test fun `the time limit closes the rest`() {
        open()
        look(plan.holdMinutes * minute)
        assertEquals(0.0, exchange.amount, 0.0)
        assertEquals(ExitReason.TIME, position.exitReason)
        assertNotNull(position.closedAt)
        assertTrue(exchange.orders.isEmpty())
    }

    @Test fun `an hourly close beyond the thesis level closes the trade`() {
        open { it.copy(invalidation = 98.0) }
        look()
        now += hour
        exchange.closes = List(39) { 100.0 } + 97.0
        exchange.price = 97.2
        look()
        assertEquals(ExitReason.INVALIDATION, position.exitReason)
        assertEquals(0.0, exchange.amount, 0.0)
    }

    @Test fun `a lost stop comes back and a stop that cannot is announced once`() {
        open()
        exchange.orders.removeAll { it.type == "STOP_MARKET" }
        look()
        assertEquals(95.0, exchange.stops.single().trigger, 0.0)
        assertTrue(events.isEmpty())
        exchange.orders.removeAll { it.type == "STOP_MARKET" }
        exchange.before = { if (it.method == "POST") FakeExchange.refused(-4045, "Reach max stop order limit.") else null }
        look(10 * minute)
        look(11 * minute)
        assertEquals(1, events.count { it is OrderEvent.StopFailed })
    }

    @Test fun `a price that passes the missing stop while it is being put back closes the trade`() {
        open { it.copy(stopKnown = false) }
        exchange.orders.removeAll { it.type == "STOP_MARKET" }
        exchange.price = 96.0
        exchange.before = {
            if (it.method == "POST" && it.path == "/fapi/v1/algoOrder") exchange.price = 94.0
            null
        }
        look()
        assertEquals("nothing holds the position any more", 0.0, exchange.amount, 0.0)
        assertEquals(ExitReason.STOP, position.exitReason)
        assertEquals(listOf("STOP"), planLines())
        assertTrue(events.isEmpty())
    }

    @Test fun `a stop that filled on the exchange is recorded on the next look`() {
        open()
        look()
        exchange.price = 94.6
        exchange.trigger(94.9)
        look(minute)
        assertEquals(ExitReason.STOP, position.exitReason)
        assertTrue(exchange.sent.isEmpty())
    }

    @Test fun `a stop that cannot be replaced leaves the old one in force`() {
        open()
        exchange.price = 103.5
        exchange.before = {
            if (it.method == "POST" && it.path == "/fapi/v1/algoOrder" && "quantity" in it.params) {
                FakeExchange.refused(-4045, "Reach max stop order limit.")
            } else {
                null
            }
        }
        look()
        assertEquals(95.0, exchange.stops.single().trigger, 0.0)
        assertEquals("nothing is sold below break-even", 4.0, exchange.amount, 0.0)
        assertNotNull(position.planFailure)
        assertFalse(exchange.unprotected)
    }

    @Test fun `a lost answer while the stop moves keeps the tighter stop and leaves nothing behind`() {
        open()
        exchange.price = 103.5
        var lost = false
        exchange.after = {
            if (!lost && it.path == "/fapi/v1/algoOrder" && "quantity" in it.params) {
                lost = true
                throw IOException("lost")
            }
        }
        look()
        assertTrue(lost)
        look(minute)
        assertEquals(2.0, exchange.amount, 0.0)
        exchange.price = 109.0
        look(minute)
        assertEquals(listOf(106.0), exchange.stops.map { it.trigger })
        assertFalse(exchange.unprotected)
    }

    @Test fun `a price that ran back while the order was on its way is no failure`() {
        open()
        exchange.price = 103.5
        exchange.before = { if (it.method == "POST") FakeExchange.refused(-2021, "Order would immediately trigger.") else null }
        look()
        assertNull(position.planFailure)
        exchange.before = { null }
        look(minute)
        assertEquals("the next look does it", 2.0, exchange.amount, 0.0)
    }

    @Test fun `a position the user changed by hand is left alone`() {
        open()
        exchange.amount = 6.0
        exchange.price = 103.5
        look()
        assertTrue(exchange.sent.isEmpty())
        assertNotNull("and the card says why", position.planFailure)
        look(plan.holdMinutes * minute)
        assertEquals(6.0, exchange.amount, 0.0)
    }

    @Test fun `only open positions the app opened with a plan on this account are run`() {
        val cases =
            listOf<(Position) -> Position>(
                { it.copy(management = null) },
                { it.copy(contextId = "other") },
                { it.copy(proposalId = null) },
                { it.copy(reconciliationUnknown = true) },
                { it.copy(closedAt = now) },
            )
        exchange.price = 104.0
        for (change in cases) {
            exchange.orders.clear()
            open(change = change)
            assertFalse(runBlocking { executor.hasManaged() })
            look()
        }
        assertTrue(exchange.calls.isEmpty())
        open()
        assertTrue(runBlocking { executor.hasManaged() })
    }

    @Test fun `protection still being placed is finished first`() {
        open()
        store.saveProposal(proposal(ProposalStatus.PENDING))
        exchange.price = 104.0
        look()
        assertTrue(exchange.calls.isEmpty())
        store.saveProposal(proposal(ProposalStatus.APPROVED))
        look()
        assertEquals(2.0, exchange.amount, 0.0)
    }

    @Test fun `an odd size stays in step with the exchange`() {
        // 2.41 - 1.2 is 1.2100000000000002 in binary.
        open(qty = 2.41)
        exchange.price = 103.5
        look()
        assertEquals(1.21, exchange.amount, 0.0)
        assertEquals(1.21, position.qty, 0.0)
        look(10 * minute)
        assertTrue(store.journal(100).none { "ambiguous" in it.text })
    }

    @Test fun `an emergency stop ends a look that is under way after its current step`() {
        open()
        exchange.price = 106.5
        var stop: Thread? = null
        exchange.after = {
            if (stop == null && it.path == "/fapi/v1/algoOrder") {
                stop = thread { runBlocking { executor.emergencyStop() } }
                stopping.await(5, TimeUnit.SECONDS)
            }
        }
        look()
        stop!!.join(5_000)
        assertEquals("no sale after it", 4.0, exchange.amount, 0.0)
        assertTrue("the stop on its way arrives", exchange.stops.single().trigger > 100.0)
        assertNull(position.management)
        assertFalse(exchange.unprotected)
    }

    @Test fun `an emergency stop ends every plan and keeps the protection`() {
        open()
        store.saveProposal(proposal(ProposalStatus.PENDING).copy(id = "p2", management = plan))
        runBlocking { executor.emergencyStop() }
        assertNull(position.management)
        assertNull(store.proposal("p2")!!.management)
        exchange.price = 104.0
        look()
        assertEquals(4.0, exchange.amount, 0.0)
        assertEquals(95.0, exchange.stops.single().trigger, 0.0)
        assertEquals(110.0, exchange.targets.single().trigger, 0.0)
    }

    @Test fun `with automatic trading on the agent acts at once and only downwards in risk`() {
        open()
        autonomous = true
        assertTrue(act(PositionStep.MoveStop(97.0)) is ExecResult.Done)
        assertEquals(97.0, exchange.stops.single().trigger, 0.0)
        assertEquals("H7", (act(PositionStep.MoveStop(96.0)) as ExecResult.Blocked).gate.blocks.single().rule)
        assertEquals("R9", (act(PositionStep.TakePart(0.5)) as ExecResult.Blocked).gate.blocks.single().rule)
        assertTrue(act(PositionStep.MoveTarget(112.0)) is ExecResult.Done)
        assertEquals(112.0, exchange.targets.single().trigger, 0.0)
        assertEquals("H8", (act(PositionStep.MoveTarget(99.0)) as ExecResult.Blocked).gate.blocks.single().rule)
        exchange.price = 104.0
        assertTrue(act(PositionStep.MoveStop(101.0)) is ExecResult.Done)
        assertTrue(act(PositionStep.TakePart(0.5)) is ExecResult.Done)
        assertEquals(2.0, exchange.amount, 0.0)
        assertTrue(act(PositionStep.Close) is ExecResult.Done)
        assertEquals(0.0, exchange.amount, 0.0)
        assertFalse(exchange.unprotected)
    }

    @Test fun `with approvals on or for a position of the user's own the agent only proposes`() {
        open()
        assertNull(act(PositionStep.Close))
        autonomous = true
        store.savePosition(position.copy(proposalId = null))
        assertNull(act(PositionStep.Close))
        assertTrue(exchange.calls.isEmpty())
    }

    private fun proposal(status: ProposalStatus) =
        Proposal(
            "p1", Source.SCAN, exchange.symbol, Side.LONG, 100.0, 95.0, 110.0, 98.0, "trend", "test", emptyList(), emptyMap(),
            emptyList(), now, now + hour, GateResult(true, emptyList(), emptyList(), emptyList(), null), status,
            runBlocking { client.contextId() },
        )
}
