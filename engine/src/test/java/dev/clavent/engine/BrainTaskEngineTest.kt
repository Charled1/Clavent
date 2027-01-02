package dev.clavent.engine

import dev.clavent.brain.BrainDesk
import dev.clavent.brain.BrainNative
import dev.clavent.brain.ModelPlace
import dev.clavent.chat.StreamEvent
import dev.clavent.engine.web.HttpServer
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** Background work on the real brain, against a model service that answers from a list and tools that only write down their calls. */
class BrainTaskEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val answers = CopyOnWriteArrayList<String>()
    private var asked = 0
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                x.requestBody.readBytes()
                val body = answers[asked++].toByteArray()
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
    private val desk = BrainDesk(scope) { BrainNative(tmp.root, it) }
    private val calls = TaskCalls()
    private val done = CopyOnWriteArrayList<String>()
    private val stream = CopyOnWriteArrayList<StreamEvent>()
    private var brainOn = true
    private var keyed = true

    private class Tool(
        override val name: String,
        override val risk: Risk,
    ) : PhoneTool {
        override val description = "$name does it"
        override val inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object")))
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = error("only through the door")
    }

    private val texts =
        object : TaskTexts {
            override fun trouble(why: ChatTrouble) = why.name

            override fun engineClosed() = "closed"

            override fun noAnswer() = "no answer"

            override fun needsCheck(unconfirmed: String?) = "check"

            override fun notificationFailed() = "not notified"
        }

    @Test fun coolingDuringARunDoesNotReplayCompletedSteps() =
        runBlocking {
            answers += call("sms_read")
            answers += words("finished")
            val hot = kotlinx.coroutines.CompletableDeferred<Unit>()
            val resume = kotlinx.coroutines.CompletableDeferred<Unit>()
            val task =
                engine(cool = {
                    if (done.isNotEmpty()) {
                        hot.complete(Unit)
                        resume.await()
                    }
                })
            val result = async { task.go() }
            withTimeout(10000) { hot.await() }
            assertEquals(1, asked)
            assertFalse(result.isCompleted)
            resume.complete(Unit)
            assertEquals("finished", result.await().text)
            assertEquals(1, done.size)
            assertEquals(2, asked)
        }

    private fun engine(
        cool: suspend () -> Unit = {},
        door: suspend (String, JsonObject) -> ToolResult = { name, _ -> seen(name) },
    ) = BrainTaskEngine(
        cool = cool,
        runs = { brainOn },
        desk = { desk },
        placeOf = { if (keyed) ModelPlace("openai-chat-completions", "http://127.0.0.1:${server.address.port}/v1", "k") else null },
        route = { DshRoute("openai", "m") },
        phone = { listOf(Tool("sms_read", Risk.READ), Tool("sms_send", Risk.DANGEROUS), Tool("notify_user", Risk.WRITE)) },
        call = door,
        system = { "sys" },
        taskCalls = calls,
        texts = texts,
        onStream = { _, e -> stream += e },
    )

    private suspend fun seen(name: String): ToolResult {
        val grant = currentCoroutineContext()[TaskCalls.Grant]
        done += "$name ${grant?.taskId} ${grant?.isLive()}"
        return ToolResult("ok", if (name == "sms_read") Effect.NO_CHANGE else Effect.CHANGED)
    }

    @Before fun library() {
        if (java.lang.Boolean.getBoolean("clavent.requireBrain")) {
            check(BrainNative.available) { "Missing host brain. Run bash native/beyin/build.sh host" }
        }
        assumeTrue("no brain library for this machine", BrainNative.available)
    }

    @After fun end() {
        desk.close()
        scope.cancel()
        server.stop(0)
    }

    private fun words(text: String) = """data: {"choices":[{"delta":{"content":"$text"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"

    private fun call(name: String) =
        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c$name${answers.size}","function":{"name":"$name","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"

    private suspend fun BrainTaskEngine.go(allowed: Set<String> = setOf("sms_read", "notify_user")) = run("sabah", "bak", allowed)

    @Test fun `a run reads, tells the user and gives the last words`() =
        runBlocking {
            answers += call("sms_read")
            answers += call("notify_user")
            answers += words("Bitti")
            val r = engine().go()
            assertEquals("Bitti", r.text)
            assertTrue(r.toString(), r.ok)
            assertTrue(r.notifyCalled)
            assertEquals(listOf("sms_read sabah true", "notify_user sabah true"), done.toList())
            assertEquals("the grant is gone with the run", 0, calls.activeGrants())
            assertFalse(calls.taskRunning)
            assertEquals(2, stream.filterIsInstance<StreamEvent.ToolResult>().size)
            assertEquals(1, stream.filterIsInstance<StreamEvent.Done>().size)
        }

    @Test fun `a failed tool is not passed off as done`() =
        runBlocking {
            answers += call("sms_read")
            answers += words("Hepsi tamam")
            val r = engine { _, _ -> ToolResult("no permission", Effect.NEEDS_USER) }.go()
            assertFalse(r.ok)
            assertEquals("check", r.text)
            assertTrue(r.approvalRequested)
        }

    @Test fun `the user's stop ends it with that reason and nothing more is asked`() =
        runBlocking {
            answers += call("sms_read")
            val begun = CopyOnWriteArrayList<Int>()
            val e =
                engine { _, _ ->
                    begun += 1
                    awaitCancellation()
                }
            val run = async(Dispatchers.Default) { e.go() }
            withTimeout(10_000) { while (begun.isEmpty()) delay(5) }
            e.stop("sabah", "Durduruldu")
            val r = withTimeout(5_000) { run.await() }
            assertFalse(r.ok)
            assertEquals("Durduruldu", r.text)
            assertEquals(1, asked)
        }

    @Test fun missingKeyOrLibraryCannotStartWork() =
        runBlocking {
            keyed = false
            assertEquals("NO_KEY", engine().go().text)
            keyed = true
            brainOn = false
            assertEquals("NO_BRAIN", engine().go().text)
            assertEquals(0, asked)
        }
}
