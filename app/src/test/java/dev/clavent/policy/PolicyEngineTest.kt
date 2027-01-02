package dev.clavent.policy

import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEngineTest {
    private fun tool(
        risk: Risk,
        group: String = "screen",
        unlock: Boolean = true,
        name: String = "t",
    ) = object : PhoneTool {
        override val name = name
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val risk = risk
        override val needsUnlock = unlock
        override val group = group

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult = error("unused")
    }

    private fun check(
        t: PhoneTool,
        guard: FakeGuard = FakeGuard(),
        approvals: FakeApprovals = FakeApprovals(),
    ) = runBlocking { PolicyEngine(guard, approvals).check(t) }

    @Test fun `read and write run`() {
        assertEquals(Decision.Allow, check(tool(Risk.READ)))
        assertEquals(Decision.Allow, check(tool(Risk.WRITE)))
    }

    @Test fun `dangerous is always denied`() {
        assertTrue(check(tool(Risk.DANGEROUS)) is Decision.Deny)
    }

    @Test fun `locked phone blocks tools that need unlock`() {
        assertTrue(check(tool(Risk.READ), FakeGuard(locked = true)) is Decision.NeedsUser)
        assertEquals(Decision.Allow, check(tool(Risk.READ, unlock = false), FakeGuard(locked = true)))
    }

    @Test fun `screen writes are blocked in financial apps but reads are not`() {
        val bank = FakeGuard(app = "com.garanti.cepsubesi" to "Garanti BBVA Mobil")
        assertTrue(check(tool(Risk.WRITE), bank) is Decision.NeedsUser)
        assertEquals(Decision.Allow, check(tool(Risk.READ), bank))
        assertEquals(Decision.Allow, check(tool(Risk.WRITE, group = "apps"), bank))
    }

    @Test fun `user exemption lifts the finance heuristic for that package only`() {
        val wallet = FakeGuard(app = "com.droid4you.application.wallet" to "Wallet")
        val exempt = { setOf("com.droid4you.application.wallet") }
        assertTrue(check(tool(Risk.WRITE), wallet) is Decision.NeedsUser)
        assertEquals(Decision.Allow, runBlocking { PolicyEngine(wallet, FakeApprovals(), { emptySet() }, exempt).check(tool(Risk.WRITE)) })
        val bank = FakeGuard(app = "com.garanti.cepsubesi" to "Garanti BBVA")
        assertTrue(
            runBlocking { PolicyEngine(bank, FakeApprovals(), { emptySet() }, exempt).check(tool(Risk.WRITE)) } is Decision.NeedsUser,
        )
    }

    @Test fun `groups turned off in settings are refused`() {
        val off = runBlocking { PolicyEngine(FakeGuard(), FakeApprovals(), { setOf("screen") }).check(tool(Risk.READ)) }
        assertTrue(off is Decision.NeedsUser)
        assertEquals(
            Decision.Allow,
            runBlocking {
                PolicyEngine(FakeGuard(), FakeApprovals(), { setOf("screen") }).check(tool(Risk.READ, group = "apps"))
            },
        )
    }

    @Test fun `revoked task grant cannot pass an approval wait`() {
        val calls = TaskCalls()
        val grant = TaskCalls.Grant("t1", setOf("t"))
        val token = calls.register(grant)
        val revoking =
            object : Approvals {
                override suspend fun request(
                    tool: String,
                    title: String,
                    detail: String,
                ): Boolean {
                    calls.unregister(token)
                    return true
                }
            }
        val policy = PolicyEngine(FakeGuard(), revoking)
        val decision = runBlocking { withContext(grant) { policy.check(tool(Risk.SENSITIVE)) } }
        assertTrue(decision is Decision.NeedsUser)
        val escalated = runBlocking { withContext(grant) { policy.context(tool(Risk.WRITE)).requestApproval("t", "d") } }
        assertTrue(!escalated)
    }

    @Test fun `revoked task grant is denied before a read runs`() {
        val calls = TaskCalls()
        val grant = TaskCalls.Grant("t2", setOf("t"))
        val token = calls.register(grant)
        calls.unregister(token)
        val decision = runBlocking { withContext(grant) { PolicyEngine(FakeGuard(), FakeApprovals()).check(tool(Risk.READ)) } }
        assertTrue(decision is Decision.Deny)
    }

    @Test fun `sensitive asks the phone and respects a no`() {
        val no = FakeApprovals(answer = false)
        assertTrue(check(tool(Risk.SENSITIVE), approvals = no) is Decision.NeedsUser)
        assertEquals(1, no.asked.size)
        assertEquals(Decision.Allow, check(tool(Risk.SENSITIVE), approvals = FakeApprovals(answer = true)))
    }

    /** F5 (ADR-0065): in Ask mode every non-READ action shows a card; a WRITE tool must ask and respect a no. */
    @Test fun `write asks the phone in ask mode and respects a no`() {
        val no = FakeApprovals(answer = false)
        assertTrue(check(tool(Risk.WRITE, name = "clipboard_write"), approvals = no) is Decision.NeedsUser)
        assertEquals(1, no.asked.size)
        val yes = FakeApprovals(answer = true)
        assertEquals(Decision.Allow, check(tool(Risk.WRITE, name = "file_write"), approvals = yes))
        assertEquals(1, yes.asked.size)
    }

    /** F5 (ADR-0065): READ tools never card, whatever the answer would be. */
    @Test fun `read never asks`() {
        val no = FakeApprovals(answer = false)
        assertEquals(Decision.Allow, check(tool(Risk.READ, name = "notif_read"), approvals = no))
        assertEquals(0, no.asked.size)
    }

    private fun withUnlocker(
        guard: FakeGuard,
        opens: Boolean,
        calls: IntArray,
    ) = PolicyEngine(guard, FakeApprovals(), unlocker = {
        calls[0]++
        if (opens) guard.locked = false
        opens
    })

    @Test fun `locked phone continues when the unlocker opens it`() {
        val calls = IntArray(1)
        val d = runBlocking { withUnlocker(FakeGuard(locked = true), true, calls).check(tool(Risk.WRITE)) }
        assertEquals(Decision.Allow, d)
        assertEquals(1, calls[0])
    }

    @Test fun `failed unlock keeps asking the user`() {
        val calls = IntArray(1)
        val d = runBlocking { withUnlocker(FakeGuard(locked = true), false, calls).check(tool(Risk.WRITE)) }
        assertTrue(d is Decision.NeedsUser)
        assertEquals(1, calls[0])
    }

    @Test fun `unlocker is not called when unlocked or tool needs no unlock`() {
        val calls = IntArray(1)
        runBlocking {
            withUnlocker(FakeGuard(locked = false), true, calls).check(tool(Risk.WRITE))
            withUnlocker(FakeGuard(locked = true), true, calls).check(tool(Risk.READ, unlock = false))
        }
        assertEquals(0, calls[0])
    }

    private fun cmd(c: String) = kotlinx.serialization.json.buildJsonObject { put("command", JsonPrimitive(c)) }

    @Test fun `shell input is blocked in financial apps too`() {
        val bank = FakeGuard(app = "com.garanti.cepsubesi" to "Garanti BBVA Mobil")
        val shell = tool(Risk.SENSITIVE, group = "system", unlock = false, name = "android_shell")
        assertTrue(runBlocking { PolicyEngine(bank, FakeApprovals()).check(shell, cmd("input tap 1 1")) } is Decision.NeedsUser)
        assertEquals(Decision.Allow, runBlocking { PolicyEngine(bank, FakeApprovals()).check(shell, cmd("settings get global x")) })
    }

    @Test fun `the agent acts on Orion's own Futures screen, real orders still need the fingerprint (user 2026-12-06)`() {
        val orion = FakeGuard(app = "dev.clavent" to "Orion")
        val engine = PolicyEngine(orion, FakeApprovals())
        assertEquals(Decision.Allow, runBlocking { engine.check(tool(Risk.WRITE)) })
        assertEquals(Decision.Allow, runBlocking { engine.check(tool(Risk.WRITE, name = "screen_scroll")) })
        val shell = tool(Risk.SENSITIVE, group = "system", unlock = false, name = "android_shell")
        assertEquals(Decision.Allow, runBlocking { engine.check(shell, cmd("input keyevent KEYCODE_BACK")) })
    }

    @Test fun `what Android has not allowed is told before any card`() {
        val approvals = FakeApprovals()
        val said = runBlocking { PolicyEngine(FakeGuard(), approvals, lacking = { _, _ -> "PERMISSION_CARD files: x" }).check(tool(Risk.WRITE)) }
        assertEquals(Decision.NeedsUser("PERMISSION_CARD files: x"), said)
        assertTrue(approvals.asked.isEmpty())
    }
}
