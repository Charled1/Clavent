package dev.clavent.engine

import dev.clavent.engine.web.HttpServer
import dev.clavent.mcp.Effect
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.Risk
import dev.clavent.policy.ApprovalAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** A server the user added, its tools and its calls. */
class RemoteToolsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = CopyOnWriteArrayList<Pair<String, String?>>()

    @Volatile private var forgets = false
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val o = Json.parseToJsonElement(String(x.requestBody.readBytes())).jsonObject
                val method = (o["method"] as JsonPrimitive).content
                asked += method to x.requestHeaders.entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.first()
                val id = o["id"]
                val result =
                    when (method) {
                        "initialize" -> """{"protocolVersion":"2025-06-18"}"""
                        "tools/list" -> """{"tools":[{"name":"ara","description":"looks","annotations":{"readOnlyHint":true}},{"name":"yaz","description":"writes"},{"name":"kötü ad!"}]}"""
                        else -> """{"content":[{"type":"text","text":"bulundu"}]}"""
                    }
                val gone = method == "tools/call" && forgets
                if (gone) forgets = false
                val stream = method == "tools/call"
                val out = (if (stream) "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\ndata: {\"id\":$id,\"result\":$result}\n\n" else "{\"id\":$id,\"result\":$result}").toByteArray()
                x.responseHeaders.add("Content-Type", if (stream) "text/event-stream" else "application/json")
                x.responseHeaders.add("Mcp-Session-Id", "s1")
                x.sendResponseHeaders(if (gone) 404 else 200, out.size.toLong())
                x.responseBody.use { it.write(out) }
            }
            start()
        }
    private var allowed = true
    private val remote =
        RemoteTools(
            scope,
            { listOf(RemoteMcpServer("docs", "Docs", "http://127.0.0.1:${server.address.port}/mcp") to "anahtar") },
            { if (allowed) ApprovalAnswer.ALLOWED else ApprovalAnswer(false, null) },
            { _, _, action -> action() },
        )

    @After fun end() {
        scope.cancel()
        server.stop(0)
    }

    private fun call(name: String) = runBlocking { remote.call("s", name, JsonObject(emptyMap())) }

    @Test fun `its tools stand beside the phone's and answer`() =
        runBlocking {
            remote.ready()
            assertEquals(listOf("mcp__docs__ara" to Risk.READ, "mcp__docs__yaz" to Risk.SENSITIVE), remote.tools.map { it.name to it.risk })
            val r = call("mcp__docs__ara")
            assertEquals(Effect.NO_CHANGE, r.effect)
            assertTrue("bulundu" in r.text)
            assertEquals(Effect.CHANGED, call("mcp__docs__yaz").effect)
            assertTrue("every call carries the key", asked.all { it.second == "Bearer anahtar" })
        }

    @Test fun `a call that is not approved is not sent`() =
        runBlocking {
            remote.ready()
            allowed = false
            assertEquals(Effect.NEEDS_USER, call("mcp__docs__yaz").effect)
            assertTrue(asked.none { it.first == "tools/call" })
        }

    @Test fun `a server that started anew is greeted again`() =
        runBlocking {
            remote.ready()
            forgets = true
            assertEquals(Effect.NO_CHANGE, call("mcp__docs__ara").effect)
            assertEquals(2, asked.count { it.first == "initialize" })
        }
}
