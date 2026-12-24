package dev.clavent.policy

import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0051: the per-app access matrix only adds a card or a refusal; it never lifts an existing rule. */
class PolicyEngineAccessTest {
    private fun tool(
        risk: Risk,
        name: String = "screen_tap",
    ) = object : PhoneTool {
        override val name = name
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val risk = risk
        override val needsUnlock = false
        override val group = "screen"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult = error("unused")
    }

    private val whatsapp = FakeGuard(app = "com.whatsapp" to "WhatsApp")

    private fun engine(
        approvals: FakeApprovals,
        level: AccessLevel,
        guard: FakeGuard = whatsapp,
    ) = PolicyEngine(guard, approvals, appAccess = { pkg, _ -> if (pkg == "com.whatsapp") level else AccessLevel.ALLOW })

    @Test fun `off refuses in that app`() {
        val a = FakeApprovals()
        val d = runBlocking { engine(a, AccessLevel.OFF).check(tool(Risk.WRITE)) }
        assertTrue(d is Decision.NeedsUser)
        assertTrue(a.asked.isEmpty())
    }

    @Test fun `ask shows a card before a plain write`() {
        val a = FakeApprovals(answer = true)
        assertEquals(Decision.Allow, runBlocking { engine(a, AccessLevel.ASK).check(tool(Risk.WRITE)) })
        assertEquals(1, a.asked.size)
        val no = FakeApprovals(answer = false)
        assertTrue(runBlocking { engine(no, AccessLevel.ASK).check(tool(Risk.WRITE)) } is Decision.NeedsUser)
    }

    @Test fun `a stored ask rule asks inside AlwaysAsk even under full approval`() {
        val a = FakeApprovals(answer = true)
        assertEquals(Decision.Allow, runBlocking { engine(a, AccessLevel.ASK).check(tool(Risk.WRITE)) })
        assertEquals(listOf(true), a.alwaysAskSeen)
    }

    @Test fun `a default-derived ask (no stored rule) asks through the normal outward path`() {
        // No stored rule + SEND from the shared default: card in ask mode, marked Outward so auto
        // mode cannot approve it, but NOT AlwaysAsk so full approval / the quiet window still can.
        val a = FakeApprovals(answer = true)
        val engine = engine(a, AccessLevel.ASK_OUTWARD)
        assertEquals(Decision.Allow, runBlocking { engine.check(tool(Risk.WRITE)) })
        assertEquals(listOf(false), a.alwaysAskSeen)
        assertEquals(listOf(true), a.outwardSeen)
    }

    @Test fun `ask on a sensitive tool asks once, not twice`() {
        val a = FakeApprovals(answer = true)
        assertEquals(Decision.Allow, runBlocking { engine(a, AccessLevel.ASK).check(tool(Risk.SENSITIVE)) })
        assertEquals(1, a.asked.size)
    }

    /** ALLOW adds no card of its own; the plain F5 ask (ADR-0065) for every non-READ action still happens once. */
    @Test fun `allow keeps today's rules`() {
        val a = FakeApprovals()
        assertEquals(Decision.Allow, runBlocking { engine(a, AccessLevel.ALLOW).check(tool(Risk.WRITE)) })
        assertEquals(1, a.asked.size)
        runBlocking { engine(a, AccessLevel.ALLOW).check(tool(Risk.SENSITIVE)) }
        assertEquals(2, a.asked.size)
    }

    @Test fun `the bank rule stays first whatever the matrix says`() {
        val bank = FakeGuard(app = "com.garanti.cepsubesi" to "Garanti BBVA")
        val d = runBlocking { PolicyEngine(bank, FakeApprovals(), appAccess = { _, _ -> AccessLevel.ALLOW }).check(tool(Risk.WRITE)) }
        assertTrue(d is Decision.NeedsUser)
    }

    @Test fun `other apps are untouched`() {
        val a = FakeApprovals()
        val other = FakeGuard(app = "com.android.chrome" to "Chrome")
        assertEquals(Decision.Allow, runBlocking { engine(a, AccessLevel.OFF, other).check(tool(Risk.WRITE)) })
    }

    /** The user opens their bank while the card waits, then says yes. */
    private class BankOpens(private val guard: FakeGuard) : Approvals {
        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            guard.app = "com.garanti.cepsubesi" to "Garanti BBVA"
            return true
        }
    }

    @Test fun `a yes given with a bank in front does not reach the bank`() {
        for (level in listOf(AccessLevel.ALLOW, AccessLevel.ASK, AccessLevel.ASK_OUTWARD)) {
            val guard = FakeGuard(app = "com.whatsapp" to "WhatsApp")
            val d = runBlocking { PolicyEngine(guard, BankOpens(guard), appAccess = { _, _ -> level }).check(tool(Risk.WRITE)) }
            assertTrue("$level: $d", d is Decision.NeedsUser)
        }
    }

    @Test fun `a tool's own question is not answered for a bank that came in front`() {
        val guard = FakeGuard(app = "com.whatsapp" to "WhatsApp")
        assertEquals(false, runBlocking { PolicyEngine(guard, BankOpens(guard)).context(tool(Risk.WRITE)).requestApproval("t", "d") })
        val exempt = PolicyEngine(guard, BankOpens(guard), financeExempt = { setOf("com.garanti.cepsubesi") })
        assertEquals(true, runBlocking { exempt.context(tool(Risk.WRITE)).requestApproval("t", "d") })
    }
}
