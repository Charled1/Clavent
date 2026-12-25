package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A9 (2026-12-04): a refused approval says why, so "the user declined" is never said when nobody was asked. */
class ApprovalAnswerTest {
    private val files = "/data/user/0/dev.clavent/files"

    private fun dsh(
        approvals: Approvals,
        allow: Map<String, Set<String>> = emptyMap(),
        timeoutMs: Long = 5_000L,
    ) = DshApprovals(
        approvals = approvals,
        audit = {},
        taskAllow = { allow[it] },
        strings = { _, _ -> "t" },
        dshHome = "$files/dsh-home",
        engineRoot = "$files/engine",
        timeoutMs = timeoutMs,
    )

    private fun req(
        tool: String,
        command: String,
        session: String = "chat-1",
    ) = ApprovalRequest(session, tool, null, JsonObject(mapOf("command" to JsonPrimitive(command))))

    private class Fixed(private val answer: ApprovalAnswer) : Approvals {
        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ) = answer.allowed

        override suspend fun ask(
            tool: String,
            title: String,
            detail: String,
        ) = answer
    }

    @Test fun `each kind of refusal reaches the engine with its own code`() =
        runBlocking {
            val user = dsh(Fixed(ApprovalAnswer.refused(Refusal.USER_DENIED)))
            assertEquals(Refusal.USER_DENIED, user.answer(req("bash", "ls /sdcard")).refusal)
            assertEquals(Refusal.HARDLINE, user.answer(req("bash", "reboot")).refusal)
            assertEquals(Refusal.TASK_ALLOW_LIST, user.answer(req("bash", "ls", session = "auto_1_x")).refusal)
            val unseen = dsh(Fixed(ApprovalAnswer.refused(Refusal.UNSEEN)))
            assertEquals(Refusal.UNSEEN, unseen.answer(req("bash", "ls /sdcard")).refusal)
            val silent =
                dsh(
                    object : Approvals {
                        override suspend fun request(
                            tool: String,
                            title: String,
                            detail: String,
                        ): Boolean = awaitCancellation()
                    },
                    timeoutMs = 50,
                )
            assertEquals(Refusal.NOT_ANSWERED, silent.answer(req("bash", "ls /sdcard")).refusal)
            val yes = dsh(Fixed(ApprovalAnswer.ALLOWED)).answer(req("bash", "ls /sdcard"))
            assertTrue(yes.allowed)
            assertEquals(null, yes.refusal)
        }

    @Test fun `only a tap on deny is called the user's refusal`() {
        for (r in Refusal.entries) {
            val text = r.message("bash")
            assertEquals(r.name, r == Refusal.USER_DENIED, text.contains("declined"))
            assertTrue(text, text.contains("bash"))
        }
        assertTrue(Refusal.UNSEEN.message("bash").contains("notification"))
        assertTrue(Refusal.NOT_ANSWERED.message("bash").contains("60"))
        assertEquals("approval_timeout", Refusal.NOT_ANSWERED.code)
        assertFalse(Refusal.entries.map { it.code }.any { it.isBlank() })
    }

    @Test fun `a phone tool refused without asking does not blame the user`() =
        runBlocking {
            val engine =
                PolicyEngine(
                    object : DeviceGuard {
                        override fun isLocked() = false

                        override fun foregroundApp() = "p" to null
                    },
                    Fixed(ApprovalAnswer.refused(Refusal.NOT_ANSWERED)),
                )
            val d = engine.check(SensitiveTool)
            assertTrue(d is Decision.NeedsUser)
            val reason = (d as Decision.NeedsUser).reason
            assertFalse(reason, reason.contains("declined"))
            assertTrue(reason, reason.contains("60"))
        }

    @org.junit.Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    private object SensitiveTool : PhoneTool {
        override val name = "sms_send"
        override val description = "d"
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.SENSITIVE
        override val group = "comms"
        override val needsUnlock = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = ToolResult("x", Effect.CHANGED)
    }
}
