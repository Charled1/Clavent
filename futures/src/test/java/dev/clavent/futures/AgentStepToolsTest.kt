package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What the agent does to an open real position: at once while the user leaves trading to it, on a card otherwise (ADR-0088). */
class AgentStepToolsTest {
    private val now = 1_700_000_000_000L / Timeframe.H1.millis * Timeframe.H1.millis + 600_000L
    private val rules = RuleSet(leverage = 10)
    private val exchange = FakeExchange { now }
    private val client = BinanceFutures(exchange, { "https://testnet.binancefuture.com" }, { "key" to "secret" }, { now })
    private val store = InMemoryFuturesStore()
    private val sync = AccountSync(client, store, { rules }) { now }
    private var autonomous = true
    private val executor =
        OrderExecutor(
            client,
            store,
            { rules },
            { sync.sync(it) },
            { error("no entry here") },
            {},
            {},
            autonomous = { autonomous },
        ) { now }
    private val futures = Futures(store, client, sync, executor, { rules }, { 24 }, {}, { now })

    private val position get() = store.positions(Kind.REAL).single()

    private fun open(proposalId: String? = "p1") {
        exchange.open(Side.LONG, 4.0, 95.0, 110.0)
        store.savePosition(
            Position(
                "real-1", Kind.REAL, proposalId, exchange.symbol, Side.LONG, 100.0, 4.0, 95.0, 110.0, now, now,
                originalQty = 4.0, initialRisk = 20.0, contextId = runBlocking { client.contextId() },
            ),
        )
    }

    private fun call(
        tool: String,
        vararg args: Pair<String, Any>,
    ): ToolResult =
        runBlocking {
            futuresTools(futures).first { it.name == tool }.execute(
                JsonObject(args.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }),
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = error("no approval is asked")
                },
            )
        }

    private fun stop(
        key: String,
        value: Number,
    ) = call("futures_stop_propose", "position_id" to "real-1", key to value)

    private fun act(
        action: String,
        vararg args: Pair<String, Any>,
    ) = call("futures_action_propose", "action" to action, *args)

    @Test fun `a tighter stop is in force at once and a looser one is refused`() {
        open()
        val done = stop("new_stop", 97.0)
        assertEquals(done.text, Effect.CHANGED, done.effect)
        assertTrue(done.text, done.text.startsWith("DONE") && "stop=97.0" in done.text)
        assertEquals(97.0, exchange.stops.single().trigger, 0.0)
        assertEquals(Effect.FAILED, stop("new_stop", 96.0).effect)
        assertEquals(97.0, exchange.stops.single().trigger, 0.0)
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun `a part is sold at once but only behind a stop at break-even`() {
        open()
        exchange.price = 104.0
        val early = stop("partial_fraction", 0.5)
        assertEquals(Effect.FAILED, early.effect)
        assertTrue(early.text, early.text.startsWith("REFUSED") && "R9" in early.text)
        stop("new_stop", 101.0)
        assertEquals(Effect.CHANGED, stop("partial_fraction", 0.5).effect)
        assertEquals(2.0, exchange.amount, 0.0)
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun `target and close happen at once`() {
        open()
        assertEquals(Effect.CHANGED, act("take_profit", "position_id" to "real-1", "price" to 112.0).effect)
        assertEquals(112.0, exchange.targets.single().trigger, 0.0)
        val closed = act("close", "position_id" to "real-1")
        assertEquals(closed.text, Effect.CHANGED, closed.effect)
        assertEquals(0.0, exchange.amount, 0.0)
        assertNotNull(position.closedAt)
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun `a waiting entry is withdrawn at once and a fill that came first is kept`() {
        val proposal =
            Proposal(
                "p1", Source.SCAN, exchange.symbol, Side.LONG, 100.0, 95.0, 110.0, 98.0, "trend", "test", emptyList(), emptyMap(),
                emptyList(), now, now + 60_000L, GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.PENDING,
                runBlocking { client.contextId() }, pendingUntil = now + 3_600_000L,
            )
        store.saveProposal(proposal)
        exchange.history["cp-p1"] = FakeExchange.Past(0.0, 0.0, "NEW")
        assertEquals(Effect.CHANGED, act("cancel_entry", "proposal_id" to "p1").effect)
        assertEquals(ProposalStatus.EXPIRED, store.proposal("p1")!!.status)

        store.saveProposal(proposal)
        exchange.history["cp-p1"] = FakeExchange.Past(4.0, 100.0, "FILLED")
        exchange.amount = 4.0
        val late = act("cancel_entry", "proposal_id" to "p1")
        assertTrue(late.text, late.text.startsWith("FILLED") && position.id in late.text)
        assertEquals(95.0, exchange.stops.single().trigger, 0.0)
    }

    @Test fun `a lost answer is reported as unknown`() {
        open()
        exchange.after = { if (it.method == "POST") throw IOException("lost") }
        val result = act("close", "position_id" to "real-1")
        assertEquals(Effect.UNKNOWN, result.effect)
        assertTrue(result.text, "futures_account" in result.text)
    }

    @Test fun `with approvals on every step waits on a card`() {
        open()
        autonomous = false
        stop("new_stop", 97.0)
        stop("partial_fraction", 0.5)
        act("take_profit", "position_id" to "real-1", "price" to 112.0)
        act("close", "position_id" to "real-1")
        assertEquals(4, store.openCards().size)
        assertTrue(exchange.sent.isEmpty())
    }

    @Test fun `a position the user opened stays the user's`() {
        open(proposalId = null)
        val result = act("close", "position_id" to "real-1")
        assertTrue(result.text, "card=" in result.text)
        assertEquals(1, store.openCards().size)
        assertTrue(exchange.sent.isEmpty())
    }

    @Test fun `the account shows how far a plan is and why its last step failed`() {
        open()
        store.savePosition(
            position.copy(
                management = PositionPlan(0.3, 0.6, 0.5, 1.5, 3, 600),
                planStep = 1,
                planFailure = "refused",
                invalidation = 98.0,
            ),
        )
        val text = call("futures_position_detail", "position_id" to "real-1").text
        for (part in listOf("\"plan\":{", "\"first\":103.0", "\"second\":106.0", "\"partsTaken\":1", "\"weakCloses\":3", "\"invalidation\":98.0", "\"lastFailure\":\"refused\"")) {
            assertTrue("$part in $text", part in text)
        }
    }
}
