package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryApprovalRedactionTest {
    private class RecordingApprovals : Approvals {
        val asked = mutableListOf<String>()

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            asked += detail
            return true
        }
    }

    @Test fun secretMemoryIsDeniedBeforeApprovalAndAuditIsRedacted() {
        val approvals = RecordingApprovals()
        val audit = mutableListOf<String>()
        val dsh =
            DshApprovals(
                approvals = approvals,
                audit = { audit += it },
                taskAllow = { null },
                strings = { _, _ -> "title" },
                dshHome = "/data/user/0/dev.clavent/files/dsh-home",
                engineRoot = "/data/user/0/dev.clavent/files/engine",
            )
        val secrets =
            listOf(
                "hunter2" to "x".repeat(700) + " password: hunter2",
                "hunter2" to "şifrem: hunter2",
                "abcdefghijklmnop" to "api_key: \"abcdefghijklmnop\"",
            )
        secrets.forEach { (raw, text) ->
            val request =
                ApprovalRequest(
                    "chat-1",
                    "mcp__phone__memory_save",
                    null,
                    buildJsonObject {
                        put("kind", JsonPrimitive("fact"))
                        put("text", JsonPrimitive(text))
                    },
                )
            assertFalse(runBlocking { dsh.decide(request) })
            assertFalse(audit.joinToString().contains(raw))
        }
        val secretId =
            ApprovalRequest(
                "chat-1",
                "memory_save",
                null,
                buildJsonObject {
                    put("kind", JsonPrimitive("fact"))
                    put("text", JsonPrimitive("ordinary"))
                    put("id", JsonPrimitive("api_key: \"abcdefghijklmnop\""))
                },
            )
        assertFalse(runBlocking { dsh.decide(secretId) })
        assertFalse(audit.joinToString().contains("abcdefghijklmnop"))
        assertTrue("secret content must not reach an approval card", approvals.asked.isEmpty())
        assertTrue(audit.joinToString().contains("secret-like content"))
    }

    @Test fun ordinaryMemoryStillReachesTheNormalApprovalPath() {
        val approvals = RecordingApprovals()
        val dsh =
            DshApprovals(
                approvals = approvals,
                audit = {},
                taskAllow = { null },
                strings = { _, _ -> "title" },
                dshHome = "/data/user/0/dev.clavent/files/dsh-home",
                engineRoot = "/data/user/0/dev.clavent/files/engine",
            )
        val request =
            ApprovalRequest(
                "chat-1",
                "memory_save",
                null,
                JsonObject(mapOf("kind" to JsonPrimitive("preference"), "text" to JsonPrimitive("Prefer tea"))),
            )
        assertTrue(runBlocking { dsh.decide(request) })
        assertTrue(approvals.asked.single().contains("Prefer tea"))
    }
}
