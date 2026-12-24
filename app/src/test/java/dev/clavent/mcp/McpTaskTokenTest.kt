package dev.clavent.mcp

import dev.clavent.policy.Approvals
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** Task 11: a dsh task run's per-run phone-mcp token puts its calls under the task's grant, never full mode. */
class McpTaskTokenTest {
    private val port = freePort()
    private val taskCalls = TaskCalls()

    /** A sensitive phone tool: PolicyEngine asks the approvals before it runs. */
    private class SendTool : PhoneTool {
        override val name = "notif_reply"
        override val description = "test\nPolicy: always asks."
        override val inputSchema = buildJsonObject { put("type", "object") }
        override val risk = Risk.SENSITIVE
        override val needsUnlock = false
        override val group = "notify"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = ToolResult("sent", Effect.CHANGED)
    }

    /** The approval center's gate with full mode on; a call that would reach the user card counts as asked. */
    private inner class FullMode : Approvals {
        val grants = CopyOnWriteArrayList<String>()
        val askedUser = CopyOnWriteArrayList<String>()

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            val grant = currentCoroutineContext()[TaskCalls.Grant]
            grants += grant?.taskId ?: "-"
            return when (
                taskCalls.verdict(
                    tool,
                    autoActive = false,
                    fullActive = true,
                    grant = grant,
                    phoneMcp = currentCoroutineContext()[TaskCalls.PhoneMcp] != null,
                )
            ) {
                TaskCalls.Verdict.APPROVE -> true
                TaskCalls.Verdict.DENY -> false
                TaskCalls.Verdict.ASK -> {
                    askedUser += tool
                    false
                }
            }
        }
    }

    private val approvals = FullMode()
    private val server =
        McpHttpServer(McpHandler(listOf(SendTool()), PolicyEngine(FakeGuard(), approvals)), { "secret" }, port, taskCalls)

    @Before fun start() {
        server.start()
    }

    @After fun stop() = server.stop()

    private fun call(token: String): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.outputStream.use {
            it.write("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"notif_reply","arguments":{}}}""".toByteArray())
        }
        val code = conn.responseCode
        val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        return code to text
    }

    @Test fun taskTokenCallRunsUnderItsGrantAndIsNotAutoApprovedByFullMode() {
        val token = taskCalls.register(TaskCalls.Grant("t1", emptySet()))
        val (code, body) = call(token)
        assertEquals(200, code)
        // Not on the allow-list: declined, and nobody was asked.
        assertTrue(body, body.contains("declined"))
        assertEquals(listOf("t1"), approvals.grants.toList())
        assertTrue(approvals.askedUser.isEmpty())
        // The chat's own token: no grant, full mode approves as before.
        val (chatCode, chatBody) = call("secret")
        assertEquals(200, chatCode)
        assertTrue(chatBody, chatBody.contains("sent"))
        assertEquals(listOf("t1", "-"), approvals.grants.toList())
        // Once the run is over its token is refused.
        taskCalls.unregister(token)
        assertEquals(401, call(token).first)
    }

    @Test fun mainTokenIsAskedWhileAnyTaskWindowIsOpen() {
        taskCalls.enterTask()
        try {
            val (code, body) = call("secret")
            assertEquals(200, code)
            assertTrue(body, body.contains("declined"))
            assertEquals(listOf("notif_reply"), approvals.askedUser.toList())
        } finally {
            taskCalls.exitTask()
        }
        val (code, body) = call("secret")
        assertEquals(200, code)
        assertTrue(body, body.contains("sent"))
    }

    @Test fun taskTokenWithTheToolOnItsListRuns() {
        val token = taskCalls.register(TaskCalls.Grant("t2", setOf("mcp__phone__notif_reply")))
        val (_, body) = call(token)
        assertTrue(body, body.contains("sent"))
        assertTrue(approvals.askedUser.isEmpty())
    }
}

/** A currently-free loopback port (bind to zero, then release) so parallel worktrees never collide. */
private fun freePort(): Int = ServerSocket(0).use { it.localPort }
