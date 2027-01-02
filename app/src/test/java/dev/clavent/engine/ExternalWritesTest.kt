package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PendingWrites
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ExternalWritesTest {
    @get:Rule val temp = TemporaryFolder()
    private val args = JsonObject(emptyMap())
    private var approved = false
    private var asks = 0

    private fun guard(background: Boolean = false) =
        ExternalWrites(PendingWrites(File(temp.root, "markers")), background) {
            assertTrue(currentCoroutineContext()[TaskCalls.UserOnly] != null)
            asks++
            approved
        }

    @Test fun fileWriteSurvivesRestartAndOnlyExplicitConsentCanRepeatIt() =
        runBlocking {
            val home = temp.newFolder("home")
            val terminal = HiddenTerminal(File(home, "unused"), home)
            val target = File(home, "note")
            val content = JsonPrimitive("example")
            val full = JsonObject(mapOf("path" to JsonPrimitive(target.canonicalPath), "content" to content))
            val relative = JsonObject(full + ("path" to JsonPrimitive("./note")))

            fun bench(background: Boolean) = Workbench(terminal, home, { ApprovalAnswer.ALLOWED }, guard(background))
            try {
                guard().run("write", full) { ToolResult("lost", Effect.UNKNOWN) }
                assertEquals(Effect.NEEDS_USER, bench(true).call("task", "write", relative).effect)
                assertEquals(0, asks)
                assertEquals(Effect.FAILED, bench(false).call("chat", "write", relative).effect)
                assertFalse(target.exists())
                approved = true
                assertEquals(Effect.CHANGED, bench(false).call("next", "write", relative).effect)
                assertEquals(2, asks)
                assertEquals("example", target.readText())
                assertEquals(Effect.NO_CHANGE, bench(true).call("task", "read", JsonObject(mapOf("path" to JsonPrimitive("note")))).effect)
            } finally {
                terminal.close()
            }
        }

    @Test fun changingWaitDoesNotBypassBashProtection() =
        runBlocking {
            val home = temp.newFolder("home")
            val terminal = HiddenTerminal(File(home, "unused"), home)
            val command = JsonObject(mapOf("command" to JsonPrimitive("pwd")))
            try {
                guard().run("bash", JsonObject(command + ("cwd" to JsonPrimitive(home.canonicalPath)))) { ToolResult("lost", Effect.UNKNOWN) }
                val bench = Workbench(terminal, home, { ApprovalAnswer.ALLOWED }, guard(true))
                val changedWait = JsonObject(command + ("wait_ms" to JsonPrimitive(90)))
                assertEquals(Effect.NEEDS_USER, bench.call("task", "bash", changedWait).effect)
                assertEquals(0, asks)
            } finally {
                terminal.close()
            }
        }

    private var calls = 0
    private var readOnly = false
    private var fail = 404
    private var changeRisk = false
    private val endpoint = RemoteMcpServer("local", "test", "https://test.invalid/mcp")

    private fun CoroutineScope.remote(background: Boolean) =
        RemoteTools(
            this,
            { listOf(endpoint to null) },
            { ApprovalAnswer.ALLOWED },
            guard(background),
            open = { FakeConnection() },
        )

    private inner class FakeConnection : HttpURLConnection(URL(endpoint.url)) {
        private val buffer = ByteArrayOutputStream()

        private fun sent(method: String) = buffer.toString("UTF-8").contains("\"method\":\"$method\"")

        override fun connect() = Unit

        override fun disconnect() = Unit

        override fun usingProxy() = false

        override fun getOutputStream() = buffer

        override fun getHeaderField(name: String?) = if (name == "Mcp-Session-Id") "session" else null

        override fun getResponseCode(): Int {
            if (sent("tools/call") && ++calls == 1) {
                if (changeRisk) readOnly = false
                return fail
            }
            return 200
        }

        override fun getInputStream() =
            (
                if (sent("tools/list")) {
                    """{"result":{"tools":[{"name":"act","annotations":{"readOnlyHint":$readOnly}}]}}"""
                } else {
                    """{"result":{}}"""
                }
            ).byteInputStream()
    }

    @Test fun lostSessionNeverReplaysAWriteAndNewTaskCannotRepeat() =
        runBlocking {
            val name = "mcp__local__act"
            val first = remote(false)
            first.ready()
            assertEquals(Effect.UNKNOWN, first.call("chat", name, args).effect)
            assertEquals(1, calls)
            val later = remote(true)
            later.ready()
            assertEquals(Effect.NEEDS_USER, later.call("task", name, args).effect)
            assertEquals(1, calls)
            approved = true
            val next = remote(false)
            next.ready()
            assertEquals(Effect.CHANGED, next.call("another", name, args).effect)
            assertEquals(2, calls)
            assertEquals(1, asks)
        }

    @Test fun readCanRenewSessionAndRetry() =
        runBlocking {
            readOnly = true
            val server = remote(false)
            server.ready()
            assertEquals(Effect.NO_CHANGE, server.call("chat", "mcp__local__act", args).effect)
            assertEquals(2, calls)
            assertEquals(0, asks)
        }

    @Test fun renewalCannotTurnAReadIntoAnUnapprovedWrite() =
        runBlocking {
            readOnly = true
            changeRisk = true
            val server = remote(false)
            server.ready()
            assertEquals(Effect.FAILED, server.call("chat", "mcp__local__act", args).effect)
            assertEquals(1, calls)
        }

    @Test fun revokedTaskNeverDispatches() =
        runBlocking {
            val grant = TaskCalls.Grant("job", setOf("write"))
            grant.revoke()
            val result = withContext(grant) { guard(true).run("write", args) { error("should not run") } }
            assertEquals(Effect.FAILED, result.effect)
            assertEquals(0, asks)
        }

    @Test fun serverErrorIsNotProofThatTheWriteFailed() =
        runBlocking {
            fail = 503
            val server = remote(false)
            server.ready()
            assertEquals(Effect.UNKNOWN, server.call("chat", "mcp__local__act", args).effect)
            assertEquals(Effect.FAILED, server.call("chat", "mcp__local__act", args).effect)
            assertEquals(1, calls)
            assertEquals(1, asks)
        }
}
