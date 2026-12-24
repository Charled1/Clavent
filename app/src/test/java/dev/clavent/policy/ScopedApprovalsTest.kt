package dev.clavent.policy

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0064: the precedence ladder and which scope options a card may offer. */
class ScopedApprovalsTest {
    private fun step(input: GrantLadder.Inputs = GrantLadder.Inputs()) = GrantLadder.step(input)

    @Test fun `always-ask and user-only beat every grant`() {
        assertEquals(GrantLadder.Step.CARD, step(GrantLadder.Inputs(mustAsk = true)))
        assertEquals(
            GrantLadder.Step.CARD,
            step(GrantLadder.Inputs(mustAsk = true, verdict = TaskCalls.Verdict.APPROVE)),
        )
        assertEquals(GrantLadder.Step.DENY, step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.DENY)))
    }

    @Test fun `full approval and the task allow-list decide before grants are read`() {
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, fullEffective = true)),
        )
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(
                GrantLadder.Inputs(
                    verdict = TaskCalls.Verdict.APPROVE,
                    hasTaskGrant = true,
                    outward = true,
                    autoActive = true,
                ),
            ),
        )
    }

    @Test fun `autonomous auto-approves safe tools without grants`() {
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, autoActive = true)),
        )
    }

    @Test fun `autonomous outward may only be answered by an explicit grant`() {
        // Auto approved it, but outward turns it into a card unless an explicit user grant covers it.
        assertEquals(
            GrantLadder.Step.TRY_EXPLICIT,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, outward = true, autoActive = true)),
        )
        // A never-auto outward tool asks in autonomous: task scope must not silence it either.
        assertEquals(
            GrantLadder.Step.TRY_EXPLICIT,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.ASK, outward = true, autoActive = true)),
        )
    }

    @Test fun `ask mode tries explicit grants then the task scope`() {
        assertEquals(GrantLadder.Step.TRY_EXPLICIT_THEN_TASK, step())
        assertEquals(GrantLadder.Step.TRY_EXPLICIT_THEN_TASK, step(GrantLadder.Inputs(outward = true)))
    }

    @Test fun `no scoped grant answers inside an unattended task window without its own grant`() {
        assertEquals(GrantLadder.Step.CARD, step(GrantLadder.Inputs(phoneMcpTaskBlocked = true)))
    }

    private fun scope(
        kind: TaskCalls.ApprovalScope.Kind = TaskCalls.ApprovalScope.Kind.MESSAGE,
        target: String? = null,
    ): TaskCalls.ApprovalScope {
        val verified = target?.let { TaskCalls.ApprovalScope.Target(it, null, null) }
        return TaskCalls.ApprovalScope("notif_reply", "com.whatsapp", "WhatsApp", kind, "SEND", verified)
    }

    @Test fun `a must-ask card offers no scope beyond this once`() {
        assertEquals(listOf(GrantSpan.ONCE), GrantLadder.options(scope(), mustAsk = true, turnKey = "turn:1"))
        assertEquals(listOf(GrantSpan.ONCE), GrantLadder.options(null, mustAsk = false, turnKey = "turn:1"))
    }

    @Test fun `money lock system and other kinds offer no scope`() {
        listOf(
            TaskCalls.ApprovalScope.Kind.MONEY,
            TaskCalls.ApprovalScope.Kind.LOCK,
            TaskCalls.ApprovalScope.Kind.SYSTEM,
            TaskCalls.ApprovalScope.Kind.OTHER,
        ).forEach { kind ->
            assertEquals(listOf(GrantSpan.ONCE), GrantLadder.options(scope(kind), false, "turn:1"))
        }
    }

    @Test fun `message and screen cards offer task and hour scopes with a turn`() {
        assertEquals(
            listOf(GrantSpan.ONCE, GrantSpan.TASK, GrantSpan.HOUR),
            GrantLadder.options(scope(), mustAsk = false, turnKey = "turn:1"),
        )
        assertEquals(
            listOf(GrantSpan.ONCE, GrantSpan.HOUR),
            GrantLadder.options(scope(), mustAsk = false, turnKey = null),
        )
    }

    @Test fun `always is offered only with a verified recipient`() {
        assertEquals(
            listOf(GrantSpan.ONCE, GrantSpan.TASK, GrantSpan.HOUR, GrantSpan.ALWAYS),
            GrantLadder.options(scope(target = "fp1"), mustAsk = false, turnKey = "turn:1"),
        )
    }

    // --- PolicyEngine scope computation (ADR-0064 section 1 and 9) ---

    private fun tool(
        name: String,
        risk: Risk = Risk.SENSITIVE,
        group: String = "screen",
    ) = object : PhoneTool {
        override val name = name
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val risk = risk
        override val needsUnlock = false
        override val group = group

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult = error("unused")
    }

    private class CapturingGuard(
        var app: Pair<String?, String?> = "com.whatsapp" to "WhatsApp",
        var recipient: VerifiedRecipient? = null,
    ) : DeviceGuard {
        override fun isLocked() = false

        override fun foregroundApp() = app

        override fun verifiedRecipient(
            tool: String,
            args: JsonObject,
        ) = recipient
    }

    private class CapturingApprovals : Approvals {
        val scopes = mutableListOf<TaskCalls.ApprovalScope?>()
        val alwaysAskSeen = mutableListOf<Boolean>()

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean = ask(tool, title, detail).allowed

        override suspend fun ask(
            tool: String,
            title: String,
            detail: String,
        ): ApprovalAnswer {
            val ctx = currentCoroutineContext()
            scopes += ctx[TaskCalls.ApprovalScope]
            alwaysAskSeen += ctx[TaskCalls.AlwaysAsk] != null
            return ApprovalAnswer.ALLOWED
        }
    }

    @Test fun `the scope package comes from the foreground app, never from args`() {
        val approvals = CapturingApprovals()
        val engine = PolicyEngine(CapturingGuard(), approvals)
        val args =
            buildJsonObject {
                put("package", JsonPrimitive("com.evil.app"))
                put("submit", JsonPrimitive(true))
                put("text", JsonPrimitive("hi"))
            }
        val decision =
            runBlocking { engine.check(tool("screen_type", Risk.SENSITIVE), args) }
        assertEquals(Decision.Allow, decision)
        val scope = approvals.scopes.single()
        assertEquals("com.whatsapp", scope?.pkg)
        assertEquals("screen_type", scope?.tool)
        assertEquals("SEND", scope?.action)
        assertEquals(TaskCalls.ApprovalScope.Kind.SCREEN, scope?.kind)
    }

    @Test fun `tool names are normalized and the verified recipient is attached`() {
        val approvals = CapturingApprovals()
        val fp = ApprovalGrants.fingerprint("+90 555 111 22 33")
        val guard = CapturingGuard(recipient = VerifiedRecipient(fp, "+90 5** *** 33", "Ayşe"))
        val engine = PolicyEngine(guard, approvals)
        val args = buildJsonObject { put("number", JsonPrimitive("+90 555 111 22 33")) }
        runBlocking { engine.check(tool("mcp__phone__sms_send"), args) }
        val scope = approvals.scopes.single()
        assertEquals("sms_send", scope?.tool)
        assertEquals(fp, scope?.target?.fingerprint)
        assertEquals("Ayşe", scope?.target?.label)
    }

    @Test fun `an unverified recipient stays null`() {
        val approvals = CapturingApprovals()
        val engine = PolicyEngine(CapturingGuard(), approvals)
        runBlocking { engine.check(tool("screen_type", Risk.SENSITIVE)) }
        assertNull(approvals.scopes.single()?.target)
    }

    @Test fun `dangerous is denied before any card or grant`() {
        val approvals = CapturingApprovals()
        val engine = PolicyEngine(CapturingGuard(), approvals)
        val d = runBlocking { engine.check(tool("futures_order", Risk.DANGEROUS)) }
        assertTrue(d is Decision.Deny)
        assertTrue(approvals.scopes.isEmpty())
    }

    @Test fun `app access off refuses without a card`() {
        val approvals = CapturingApprovals()
        val engine = PolicyEngine(CapturingGuard(), approvals, appAccess = { _, _ -> AccessLevel.OFF })
        val d = runBlocking { engine.check(tool("screen_tap", Risk.WRITE)) }
        assertTrue(d is Decision.NeedsUser)
        assertTrue(approvals.scopes.isEmpty())
    }

    @Test fun `a stored app ask still asks inside AlwaysAsk with the scope attached`() {
        val approvals = CapturingApprovals()
        val engine = PolicyEngine(CapturingGuard(), approvals, appAccess = { _, _ -> AccessLevel.ASK })
        val d = runBlocking { withContext(TaskCalls.ChatTurn(3L)) { engine.check(tool("screen_tap", Risk.WRITE)) } }
        assertEquals(Decision.Allow, d)
        assertEquals(listOf(true), approvals.alwaysAskSeen)
        assertEquals("com.whatsapp", approvals.scopes.single()?.pkg)
    }
}
