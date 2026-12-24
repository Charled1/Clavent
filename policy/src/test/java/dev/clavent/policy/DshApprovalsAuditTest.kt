package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Report B: an audit write failure must be visible (counter + DiagLog), never silently swallowed. */
class DshApprovalsAuditTest {
    private val alwaysYes =
        object : Approvals {
            override suspend fun request(
                tool: String,
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun approvals(audit: (String) -> Unit) =
        DshApprovals(
            approvals = alwaysYes,
            audit = audit,
            taskAllow = { null },
            strings = { res, arg -> "title:$res:${arg ?: ""}" },
            dshHome = "/data/user/0/dev.clavent/files/dsh-home",
            engineRoot = "/data/user/0/dev.clavent/files/engine",
            timeoutMs = TIMEOUT_MS,
        )

    private fun readReq() =
        ApprovalRequest(
            "chat-1",
            "read",
            null,
            JsonObject(mapOf("path" to JsonPrimitive("/data/user/0/dev.clavent/files/home/note.txt"))),
        )

    private fun hardlineReq() =
        ApprovalRequest(
            "chat-1",
            "bash",
            null,
            JsonObject(mapOf("command" to JsonPrimitive("reboot"))),
        )

    @Test fun auditFailureKeepsTheDecisionAndCountsTheFailure() {
        val d = approvals { throw IOException("disk full") }
        assertTrue("the approval decision stands even when the audit write fails", runBlocking { d.decide(readReq()) })
        assertEquals(1, d.auditFailureCount)
        assertFalse("the denial stands too", runBlocking { d.decide(hardlineReq()) })
        assertEquals(2, d.auditFailureCount)
    }

    @Test fun successfulAuditWriteDoesNotCount() {
        val lines = mutableListOf<String>()
        val d = approvals { lines += it }
        assertTrue(runBlocking { d.decide(readReq()) })
        assertEquals(0, d.auditFailureCount)
        assertEquals(1, lines.size)
        assertFalse(lines.single().contains("disk"))
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
