package dev.clavent.chat

import dev.clavent.engine.DshRoute
import dev.clavent.engine.FailoverReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * ROADMAP 3b-1: a dsh turn whose primary model fails with a retryable error is re-run once per backup model, in
 * order, on the same session — and never after a tool call already ran in the turn.
 */
class ChatDshRunFailoverTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakeDshEngine(scope)
    private val events = CopyOnWriteArrayList<StreamEvent>()
    private val fallbacks = CopyOnWriteArrayList<Pair<DshRoute, FailoverReason>>()
    private val primary = DshRoute("prov-a", "model-a")
    private val backup1 = DshRoute("prov-b", "model-b")
    private val backup2 = DshRoute("prov-c", "model-c")

    private val sink =
        object : ChatDshRun.Sink {
            override fun event(e: StreamEvent) {
                events += e
            }

            override fun notice(
                res: Int,
                isError: Boolean,
            ) = Unit

            override fun failed(e: Throwable) = Unit

            override fun fallback(
                to: DshRoute,
                reason: FailoverReason,
                error: String?,
            ) {
                fallbacks += to to reason
            }
        }

    @After fun tearDown() {
        engine.gens.forEach { it.die() }
        scope.cancel()
    }

    private fun run(
        backups: List<DshRoute>,
        noReplyMs: Long = ChatDshRun.NO_REPLY_MS,
        credentialCheck: suspend (DshRoute) -> Int? = { null },
    ): ChatDshRun =
        ChatDshRun(
            engine,
            scope,
            "rec-failover",
            sink,
            newSessionId = { "rec-failover" },
            noReplyMs = noReplyMs,
        ).also { r ->
            r.failoverSource =
                BackupFailoverSource(
                    backups = { backups },
                    usable = { true },
                    credentialCheck = credentialCheck,
                )
        }

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < end) {
                "timed out waiting for $what; events=$events fallbacks=$fallbacks"
            }
            Thread.sleep(10)
        }
    }

    private fun errorEvent(
        message: String,
        status: Int,
        seq: Int,
    ) = """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover",""" +
        """ "event":{"type":"turn/end","seq":$seq,"time":1,"data":{"turn":1,""" +
        """ "reason":{"kind":"error","error":{"message":"$message","code":"PROV","status":$status}}}}}}"""

    private fun successEvents(): List<String> =
        listOf(
            """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover",""" +
                """ "event":{"type":"assistant/message","seq":2,"time":2,"data":{"turn":1,"step":1,""" +
                """ "message":{"role":"assistant","content":[{"type":"text","text":"Merhaba."}]},"usage":{}}}}}""",
            """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover",""" +
                """ "event":{"type":"turn/end","seq":3,"time":3,"data":{"turn":1,""" +
                """ "reason":{"kind":"completed"}}}}}""",
        )

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content

    private fun JsonObject.param(key: String) = this["params"]!!.jsonObject[key]!!.jsonPrimitive.content

    private fun prompts(gen: Gen) = gen.frames.filter { it.method() == "session/prompt" }

    private fun sessionModels(gen: Gen) = prompts(gen).filter { it["params"]!!.jsonObject.containsKey("provider") }.map { it.param("provider") to it.param("model") }

    @Test fun authFailureFailsOverToTheBackupAndAnswersOnce() {
        val r = run(listOf(backup1))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("backup prompt") { prompts(gen).size == 2 }
        assertEquals(listOf(backup1 to FailoverReason.AUTH), fallbacks.toList())
        assertEquals(listOf("prov-b" to "model-b"), sessionModels(gen).filter { it.first == "prov-b" })
        successEvents().forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        val dones = events.filterIsInstance<StreamEvent.Done>()
        assertEquals(1, dones.size)
        assertFalse(dones.single().isError)
        assertEquals(listOf("Merhaba."), events.filterIsInstance<StreamEvent.Text>().map { it.text })
        assertEquals(
            "the retry is the same user message: no second user row id",
            1,
            events.count { it is StreamEvent.UserMessageId },
        )
        assertFalse(r.busy)
    }

    @Test fun secondBackupIsTriedWhenTheFirstAlsoFails() {
        val r = run(listOf(backup1, backup2))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("backup1 prompt") { prompts(gen).size == 2 }
        gen.send(errorEvent("Too many requests", 429, 2))
        waitFor("backup2 prompt") { prompts(gen).size == 3 }
        assertEquals(
            listOf(backup1 to FailoverReason.AUTH, backup2 to FailoverReason.RATE_LIMIT),
            fallbacks.toList(),
        )
        successEvents().forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
    }

    @Test fun anExhaustedChainSurfacesTheLastError() {
        val r = run(listOf(backup1))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("backup prompt") { prompts(gen).size == 2 }
        gen.send(errorEvent("Incorrect API key provided", 401, 2))
        waitFor("done") { events.any { it is StreamEvent.Done } }
        val done = events.filterIsInstance<StreamEvent.Done>().single()
        assertTrue(done.isError)
        assertEquals(2, prompts(gen).size)
        assertEquals(listOf(backup1 to FailoverReason.AUTH), fallbacks.toList())
        assertFalse(r.busy)
    }

    @Test fun resultArrivingWithoutStartStillPreventsReplayOnAnotherProvider() {
        val r = run(listOf(backup1))
        r.send("private", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(
            """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover","event":{"type":"tool/result","seq":1,"time":1,"data":{"turn":1,"step":1,"message":{"toolCallId":"c1","content":[{"type":"text","text":"private-result"}]}}}}}""",
        )
        gen.send(errorEvent("Too many requests", 429, 2))
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertTrue(events.any { it is StreamEvent.ToolResult })
        assertTrue(fallbacks.isEmpty())
        assertEquals(1, prompts(gen).size)
        assertEquals(1, engine.gens.size)
    }

    @Test fun aToolCallThatAlreadyRanBlocksTheFailover() {
        val r = run(listOf(backup1))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(
            """{"jsonrpc":"2.0","method":"session.event","params":{"sessionId":"rec-failover",""" +
                """ "event":{"type":"tool/call","seq":1,"time":1,"data":{"turn":1,"step":1,""" +
                """ "callId":"c1","name":"read","arguments":"{}"}}}}""",
        )
        gen.send(errorEvent("Too many requests", 429, 2))
        waitFor("done") { events.any { it is StreamEvent.Done } }
        val done = events.filterIsInstance<StreamEvent.Done>().single()
        assertTrue(done.isError)
        assertEquals("no re-run after a tool call: side effects must not repeat", 1, prompts(gen).size)
        assertTrue(fallbacks.isEmpty())
    }

    @Test fun aBackupWithoutCredentialsIsSkipped() {
        val blocked = DshRoute("prov-blocked", "model-x")
        val r =
            run(listOf(blocked, backup2)) { route ->
                if (route.provider == "prov-blocked") 7 else null
            }
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        gen.send(errorEvent("Incorrect API key provided", 401, 1))
        waitFor("backup prompt") { prompts(gen).size == 2 }
        assertEquals(listOf(backup2 to FailoverReason.AUTH), fallbacks.toList())
        assertTrue(sessionModels(gen).none { it.first == "prov-blocked" })
    }

    @Test fun noReplyBeforeAnyOutputFailsOverToTheBackup() {
        val r = run(listOf(backup1), noReplyMs = 300)
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        val gen = engine.gens.single()
        waitFor("backup prompt after the no-reply timeout") { prompts(gen).size == 2 }
        assertEquals(listOf(backup1 to FailoverReason.TIMEOUT_BEFORE_OUTPUT), fallbacks.toList())
        assertFalse("the engine stays up for the backup attempt", gen.dead)
        successEvents().forEach(gen::send)
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertFalse(events.filterIsInstance<StreamEvent.Done>().single().isError)
    }

    @Test fun userStopNeverFailsOver() {
        val r = run(listOf(backup1))
        r.send("hello", emptyList(), route = primary)
        waitFor("first prompt") { engine.gens.firstOrNull()?.let { prompts(it).isNotEmpty() } == true }
        r.stop()
        waitFor("done") { events.any { it is StreamEvent.Done } }
        assertEquals(1, prompts(engine.gens.single()).size)
        assertTrue(fallbacks.isEmpty())
        assertFalse(r.busy)
    }
}
