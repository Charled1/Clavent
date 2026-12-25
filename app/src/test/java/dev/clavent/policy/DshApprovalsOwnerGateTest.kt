package dev.clavent.policy

import dev.clavent.engine.ApprovalRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0053: engine shell/file/remote-MCP calls in a lock-screen session wait for the owner; phone tools have their own gate. */
class DshApprovalsOwnerGateTest {
    private val files = "/data/user/0/dev.clavent/files"
    private val gated = mutableListOf<String>()

    private fun dsh(owner: Boolean) =
        DshApprovals(
            approvals =
                object : Approvals {
                    override suspend fun request(
                        tool: String,
                        title: String,
                        detail: String,
                    ) = true
                },
            audit = {},
            taskAllow = { null },
            strings = { _, _ -> "" },
            dshHome = "$files/dsh-home",
            engineRoot = "$files/engine",
            ownerGate = {
                gated += it
                owner
            },
        )

    private fun req(
        tool: String,
        vararg input: Pair<String, String>,
    ) = ApprovalRequest("chat-1", tool, null, JsonObject(input.associate { it.first to JsonPrimitive(it.second) }))

    @org.junit.Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    @Test fun `shell waits for the owner and is refused without them`() =
        runBlocking {
            val a = dsh(owner = false).answer(req("Bash", "command" to "ls"))
            assertFalse(a.allowed)
            assertEquals(Refusal.OWNER_UNVERIFIED, a.refusal)
            assertEquals(listOf("Bash"), gated)
        }

    @Test fun `reads are gated too`() =
        runBlocking {
            assertFalse(dsh(owner = false).decide(req("Read", "file_path" to "/sdcard/notes.txt")))
        }

    @Test fun `phone tools are left to the policy engine's gate`() =
        runBlocking {
            assertTrue(dsh(owner = false).decide(req("mcp__phone__calendar_events")))
            assertTrue(gated.isEmpty())
        }

    @Test fun `remote MCP tools are gated`() =
        runBlocking {
            assertFalse(dsh(owner = false).decide(req("mcp__github__create_issue")))
        }

    @Test fun `local termux MCP tools are gated like remote MCP tools`() =
        runBlocking {
            assertFalse(dsh(owner = false).decide(req("mcp__termux__run_python")))
            assertTrue(dsh(owner = true).decide(req("mcp__termux__run_python")))
        }

    @Test fun `any other engine tool is gated too, only web lookups are free`() =
        runBlocking {
            assertFalse(dsh(owner = false).decide(req("memory_search")))
            assertFalse(dsh(owner = false).decide(req("todo_write")))
            gated.clear()
            assertTrue(dsh(owner = false).decide(req("web_search")))
            assertTrue(dsh(owner = false).decide(req("web_fetch")))
            assertTrue(gated.isEmpty())
        }

    @Test fun `with the owner verified the call goes on`() =
        runBlocking {
            assertTrue(dsh(owner = true).decide(req("Bash", "command" to "ls")))
        }
}
