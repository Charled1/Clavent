package dev.clavent.futures

import dev.clavent.futures.FakeExchange.Companion.refused
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A partly filled entry stays the app's until its order is finished on the exchange and the position is flat or protected. */
class PartialEntryTest {
    private var now = 1_700_000_000_000L
    private val exchange = FakeExchange { now }
    private val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
    private val store = InMemoryFuturesStore()
    private val sync = AccountSync(client, store, { RuleSet() }) { now }
    private val events = mutableListOf<OrderEvent>()
    private var executor = newExecutor()

    private fun newExecutor() = OrderExecutor(client, store, { RuleSet() }, { sync.sync(it) }, { error("no entry here") }, {}, { events += it }) { now }

    private var cancelFails = false
    private var stopFails = false
    private var closeFails = false
    private var targetFails = false

    private fun waiting() =
        runBlocking {
            store.saveProposal(
                Proposal(
                    "p1", Source.SCAN, exchange.symbol, Side.LONG, 100.0, 95.0, 110.0, 96.0, "s", "r", emptyList(), emptyMap(), emptyList(),
                    now, now + 60_000L, GateResult(true, emptyList(), emptyList(), emptyList(), null),
                    ProposalStatus.PENDING, client.contextId(), pendingUntil = now + 3_600_000L, waitMinutes = 60,
                ),
            )
            exchange.before = { call ->
                when {
                    cancelFails && call.method == "DELETE" && call.path == "/fapi/v1/order" -> throw IOException("lost")
                    stopFails && call.params["type"] == "STOP_MARKET" -> refused(-2019, "stop rejected")
                    targetFails && call.params["type"] == "TAKE_PROFIT_MARKET" -> refused(-2019, "target rejected")
                    closeFails && call.method == "POST" && call.path == "/fapi/v1/order" -> throw IOException("lost")
                    else -> null
                }
            }
        }

    private fun look() {
        now += 3_000
        runBlocking {
            sync.sync()
            executor.checkPending()
        }
    }

    private val status get() = store.proposal("p1")!!.status

    private fun onlyReduced() = assertTrue(exchange.sent.filter { it.method == "POST" && it.path == "/fapi/v1/order" }.all { it.params["reduceOnly"] == "true" })

    @Test fun `a rest that fills after a failed cancel and a refused stop is closed too`() {
        waiting()
        cancelFails = true
        stopFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        look()
        assertEquals("what filled is closed at once", 0.0, exchange.amount, 0.0)
        assertEquals("the rest is still live, so the entry stays watched", ProposalStatus.PENDING, status)

        exchange.fillEntry("cp-p1", Side.LONG, 3.0, "FILLED")
        look()
        assertEquals(0.0, exchange.amount, 0.0)
        assertEquals(ProposalStatus.FAILED, status)
        assertFalse(runBlocking { executor.hasPending() })
        val position = store.positions(Kind.REAL).single()
        assertEquals("p1", position.proposalId)
        assertNotNull(position.closedAt)
        assertEquals(4.0, position.originalQty!!, 0.0)
        assertEquals("one trade", 1, store.journal(100).count { it.event == JournalEvent.ENTRY })
        onlyReduced()
    }

    @Test fun `a restart between the looks changes nothing`() {
        waiting()
        cancelFails = true
        stopFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        look()
        exchange.fillEntry("cp-p1", Side.LONG, 2.0, "PARTIALLY_FILLED")
        executor = newExecutor()
        look()
        assertEquals(0.0, exchange.amount, 0.0)
        assertEquals(ProposalStatus.PENDING, status)
        cancelFails = false
        executor = newExecutor()
        look()
        assertEquals("CANCELED", exchange.history.getValue("cp-p1").status)
        assertEquals(ProposalStatus.FAILED, status)
        assertTrue(store.positions(Kind.REAL, true).isEmpty())
        onlyReduced()
    }

    @Test fun `a close that fails is tried on every look, also after the app was killed`() {
        waiting()
        cancelFails = true
        stopFails = true
        closeFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        repeat(3) {
            executor = newExecutor()
            look()
            assertEquals(ProposalStatus.PENDING, status)
            assertEquals(1.0, exchange.amount, 0.0)
            assertEquals("no stranger's position beside it", listOf("p1"), store.positions(Kind.REAL).map { it.proposalId })
        }
        cancelFails = false
        look()
        assertEquals("the order is finished but the position is not", ProposalStatus.PENDING, status)
        closeFails = false
        look()
        assertEquals(0.0, exchange.amount, 0.0)
        assertEquals(ProposalStatus.FAILED, status)
        assertEquals("the user hears of it once", 1, events.count { it is OrderEvent.StopFailed })
    }

    @Test fun `a stop the user placed takes the position over`() {
        waiting()
        stopFails = true
        closeFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        look()
        assertEquals(ProposalStatus.PENDING, status)
        exchange.orders += FakeExchange.Order(5, "STOP_MARKET", "SELL", 96.0, null)
        closeFails = false
        look()
        assertEquals("protected now, so it is not sold", 1.0, exchange.amount, 0.0)
        assertEquals(ProposalStatus.APPROVED, status)
        assertEquals(1, exchange.targets.size)
        assertNull(store.positions(Kind.REAL).single().closedAt)
    }

    @Test fun `a refused target does not lose sight of the rest`() {
        waiting()
        cancelFails = true
        targetFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        look()
        assertEquals(ProposalStatus.PENDING, status)
        assertEquals(1, exchange.stops.size)
        cancelFails = false
        look()
        assertEquals("CANCELED", exchange.history.getValue("cp-p1").status)
        assertEquals(ProposalStatus.FAILED, status)
        assertEquals("the stop stays", 1, exchange.stops.size)
    }

    @Test fun `a rest that fills after the stop closed the first part is closed as well`() {
        waiting()
        cancelFails = true
        exchange.fillEntry("cp-p1", Side.LONG, 1.0, "PARTIALLY_FILLED")
        look()
        assertEquals(1, exchange.stops.size)
        exchange.trigger(95.0)
        look()
        assertEquals("the rest is still live", ProposalStatus.PENDING, status)
        exchange.price = 97.0
        exchange.fillEntry("cp-p1", Side.LONG, 2.0, "FILLED")
        look()
        assertEquals(0.0, exchange.amount, 0.0)
        assertEquals(ProposalStatus.APPROVED, status)
        assertFalse(runBlocking { executor.hasPending() })
        assertEquals(1, store.positions(Kind.REAL).size)
    }
}
