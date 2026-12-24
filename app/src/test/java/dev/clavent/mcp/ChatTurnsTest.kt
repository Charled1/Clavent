package dev.clavent.mcp

import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit C.11: a stopped chat turn's pending calls and approval cards are no longer its own. */
class ChatTurnsTest {
    private val turns = ChatTurns()
    private val ledger = UnknownLedger()
    private val args: JsonObject = Json.parseToJsonElement("""{"x":1}""").jsonObject

    private fun handler(tool: PhoneTool) = McpHandler(listOf(tool), testPolicy(), ledger = ledger, chatTurns = turns)

    @Test
    fun `begin and end advance and notify`() {
        val seen = mutableListOf<Pair<String?, Long>>()
        turns.addListener { session, generation -> seen += session to generation }
        val g1 = turns.begin("s1")
        val g2 = turns.end()
        assertEquals(listOf("s1" to g1, "s1" to g2), seen)
        assertTrue(g2 > g1)
        assertFalse(turns.isCurrent(g1))
        assertTrue(turns.isCurrent(g2))
        // A session-less begin notifies with the most recent chat, captured when the turn began.
        val g3 = turns.begin(null)
        assertEquals(listOf("s1" to g1, "s1" to g2, "s1" to g3), seen)
    }

    @Test
    fun `begin for another chat allocates its own generation, notifies only it, and keeps the running chat current`() {
        val g = turns.begin("a")
        val seen = mutableListOf<Pair<String?, Long>>()
        turns.addListener { session, generation -> seen += session to generation }
        val g2 = turns.begin("b")
        assertTrue("the new chat gets its own generation, not the running chat's", g2 != g)
        assertTrue("the running chat's turn stays current for itself", turns.isCurrent("a", g))
        assertTrue("the new chat's turn is current for itself", turns.isCurrent("b", g2))
        assertTrue(turns.isCurrent(g))
        assertEquals("only the new chat is notified", listOf("b" to g2), seen)
        assertEquals("b", turns.session)
    }

    @Test
    fun `every listener is notified, a second registration does not replace the first`() {
        val first = mutableListOf<Pair<String?, Long>>()
        val second = mutableListOf<Pair<String?, Long>>()
        turns.addListener { session, generation -> first += session to generation }
        turns.addListener { session, generation -> second += session to generation }
        val ga = turns.begin("a")
        val gb = turns.begin("b")
        val gaEnd = turns.end("a")
        val expected = listOf("a" to ga, "b" to gb, "a" to gaEnd)
        assertEquals(expected, first)
        assertEquals(expected, second)
    }

    @Test
    fun `two chats running at once keep their own generations owners and expiry`() {
        var runs = 0
        val h = handler(Tool { runs++ })
        val ga = turns.begin("a")
        val gb = turns.begin("b")
        assertTrue(turns.isCurrent("a", ga))
        assertTrue(turns.isCurrent("b", gb))
        // Each chat's call is ledgered under its own session, whichever began last.
        val throwing = handler(Tool { error("boom") })
        runBlocking {
            withContext(TaskCalls.ChatTurn(ga, "a")) { throwing.call("w", args) }
            withContext(TaskCalls.ChatTurn(gb, "b")) { throwing.call("w", args) }
        }
        assertTrue("chat a's unknown result lands on a", ledger.contains("a", "w", args))
        assertTrue("chat b's unknown result lands on b", ledger.contains("b", "w", args))
        // Stopping chat a ends only a's turn: its stale call never runs, chat b's call still does.
        turns.end("a")
        val staleA = runBlocking { withContext(TaskCalls.ChatTurn(ga, "a")) { h.call("w", args) } }
        assertEquals(Effect.FAILED, staleA.effect)
        assertEquals(0, runs)
        val liveB = runBlocking { withContext(TaskCalls.ChatTurn(gb, "b")) { h.call("w", args) } }
        assertEquals(Effect.CHANGED, liveB.effect)
        assertEquals(1, runs)
        assertFalse(turns.isCurrent("a", ga))
        assertTrue(turns.isCurrent("b", gb))
    }

    @Test
    fun `approval expiry for one chat picks only that chat's older cards`() {
        fun p(
            id: Int,
            g: Long?,
            session: String?,
        ) = ApprovalCenter.Pending(id, "t", "", "", CompletableDeferred(), g, session = session)
        val staleA =
            ApprovalCenter.stale(
                listOf(p(1, 3, "a"), p(2, 5, "b"), p(3, null, "a"), p(4, 4, "a"), p(5, 2, null)),
                current = 5,
                session = "a",
            )
        assertEquals(listOf(1, 4), staleA.map { it.id })
    }

    @Test
    fun `stale turn call stops before side effect`() {
        var runs = 0
        val h = handler(Tool { runs++ })
        val g = turns.begin("s1")
        turns.end()
        val r = runBlocking { withContext(TaskCalls.ChatTurn(g)) { h.call("w", args) } }
        assertEquals(Effect.FAILED, r.effect)
        assertEquals(0, runs)
    }

    @Test
    fun `current turn call runs`() {
        var runs = 0
        val h = handler(Tool { runs++ })
        val g = turns.begin("s1")
        val r = runBlocking { withContext(TaskCalls.ChatTurn(g)) { h.call("w", args) } }
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals(1, runs)
    }

    @Test
    fun `owner uses the session`() {
        val h = handler(Tool { error("boom") })
        val g = turns.begin("s1")
        runBlocking { withContext(TaskCalls.ChatTurn(g)) { h.call("w", args) } }
        assertTrue(ledger.contains("s1", "w", args))
    }

    @Test
    fun `steer keeps generation`() {
        var runs = 0
        val h = handler(Tool { runs++ })
        val g = turns.begin("s1")
        runBlocking {
            withContext(TaskCalls.ChatTurn(g)) { h.call("w", args) }
            withContext(TaskCalls.ChatTurn(g)) { h.call("w", args) }
        }
        assertEquals(2, runs)
    }

    @Test
    fun `expiry picks cards of older generations only`() {
        fun p(
            id: Int,
            g: Long?,
        ) = ApprovalCenter.Pending(id, "t", "", "", CompletableDeferred(), g)
        val stale = ApprovalCenter.stale(listOf(p(1, 3), p(2, 5), p(3, null), p(4, 4)), current = 5)
        assertEquals(listOf(1, 4), stale.map { it.id })
    }

    private class Tool(private val onExecute: suspend () -> Unit) : PhoneTool {
        override val name = "w"
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.WRITE
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            onExecute()
            return ToolResult("ran", Effect.CHANGED)
        }
    }
}
