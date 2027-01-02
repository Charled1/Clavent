package dev.clavent.brain

import dev.clavent.brain.web.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** A whole piece of work: the desk, the real Blood brain and a model service that answers from a list. */
class BrainDeskTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val bodies = CopyOnWriteArrayList<String>()
    private val answers = CopyOnWriteArrayList<String>()
    private var status = 200
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                bodies += String(x.requestBody.readBytes())
                val body = answers.getOrElse(bodies.size - 1) { answers.last() }.toByteArray()
                x.sendResponseHeaders(status, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
    private val desk = BrainDesk(scope) { BrainNative(tmp.root, it) }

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

    @Test fun summariesKeepBoundariesEvenWhenTheLastAnswerIsEmpty() =
        runBlocking {
            val keep = "request=report only; never send; pending=check; verified=read"
            val job =
                BrainJob(
                    ModelPlace("openai-chat-completions", "http://127.0.0.1:${server.address.port}/v1", "k"),
                    "m",
                    "sys",
                    ToolShelf(tools, emptySet()),
                    retained = { keep },
                ) { error("no tools") }
            var previous = "history"
            for (answer in listOf("one", "two", "three", "")) {
                answers += words(answer)
                val messages = kotlinx.serialization.json.JsonArray(listOf(JsonObject(mapOf("role" to JsonPrimitive("user"), "text" to JsonPrimitive(previous)))))
                val result = desk.modelStep(job, "compact", messages, true)
                assertEquals(listOf(answer, keep).filter { it.isNotEmpty() }.joinToString("\n"), result.text)
                assertTrue(result.calls.isEmpty())
                previous = result.text
            }
            assertEquals(4, bodies.size)
        }

    private fun card(
        name: String,
        about: String,
        write: Boolean,
    ) = ToolCard(name, about, JsonObject(mapOf("type" to JsonPrimitive("object"))), write)

    private val tools = listOf(card("sms_read", "Reads messages", false), card("calendar_add", "Adds an event to the calendar", true))

    private fun job(hands: suspend (BrainCall) -> BrainDid) =
        BrainJob(ModelPlace("openai-chat-completions", "http://127.0.0.1:${server.address.port}/v1", "k"), "m", "sys", ToolShelf(tools, setOf("sms_read")), hands = hands)

    private fun words(text: String) = """data: {"choices":[{"delta":{"content":"$text"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"

    private fun call(
        id: String,
        name: String,
        arguments: String,
    ) =
        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"$name","arguments":${JsonPrimitive(arguments)}}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"

    @Test fun `a far tool is found, run by its own name and the answer comes back`() =
        runBlocking {
            answers += call("a", "tool_find", """{"query":"calendar add"}""")
            answers += call("b", "tool_run", """{"name":"calendar_add","arguments":{"title":"Diş"}}""")
            answers += words("Ekledim")
            val did = CopyOnWriteArrayList<BrainCall>()
            val kinds = CopyOnWriteArrayList<String>()
            val end =
                withTimeout(10_000) {
                    desk.work(
                        "t1",
                        job {
                            did += it
                            BrainDid("CHANGED", "tamam")
                        },
                        "Diş randevusu ekle",
                    ) { kinds += it.type }
                }
            assertEquals("Ekledim", end.text)
            assertTrue(end.ok)
            assertEquals("calendar_add", did.single().tool)
            assertEquals(JsonPrimitive("Diş"), did.single().arguments["title"])
            assertTrue(did.single().write)
            assertFalse("the far tool is not in the first list", bodies.first().contains("Adds an event"))
            assertTrue("its card came as an answer", bodies[1].contains("Adds an event"))
            assertEquals("turn/ended", kinds.last())
        }

    @Test fun cancellingOneOfThreeSessionsLeavesTheOtherHandsLive() =
        runBlocking {
            repeat(3) { answers += call("same", "sms_read", "{}") }
            answers += words("done")
            val entered = CopyOnWriteArrayList<String>()
            val returned = CopyOnWriteArrayList<String>()
            val release = CompletableDeferred<Unit>()
            val names = listOf("chat-a", "chat-b", "background")
            val jobs =
                names.map { name ->
                    scope.async {
                        desk.work(
                            name,
                            job {
                                entered += name
                                release.await()
                                returned += name
                                BrainDid("NO_CHANGE", name)
                            },
                            "read",
                        )
                    }
                }
            withTimeout(15_000) {
                while (entered.size < 3) delay(10)
                jobs.first().cancelAndJoin()
                release.complete(Unit)
                jobs.drop(1).forEach { assertEquals("done", it.await().text) }
            }
            assertEquals(names.sorted(), entered.sorted())
            assertEquals(names.drop(1).sorted(), returned.sorted())
        }

    @Test fun `two pieces of work at once keep to their own hands`() =
        runBlocking {
            answers += call("a", "sms_read", "{}")
            answers += call("a", "sms_read", "{}")
            answers += words("bitti")
            val hands = CopyOnWriteArrayList<String>()
            val both =
                listOf("w1", "w2").map { name ->
                    scope.launch {
                        desk.work(
                            name,
                            job {
                                hands += name
                                // Both hold a call before either asks again, or the quicker one takes both answers.
                                while (hands.size < 2) delay(5)
                                BrainDid("NO_CHANGE", "2 mesaj")
                            },
                            "bak",
                        )
                    }
                }
            withTimeout(10_000) { both.forEach { it.join() } }
            assertEquals(listOf("w1", "w2"), hands.sorted())
        }

    @Test fun `a caller that goes away stops the work`() =
        runBlocking {
            answers += call("a", "sms_read", "{}")
            answers += words("devam")
            val begun = CopyOnWriteArrayList<String>()
            val work =
                scope.launch {
                    desk.work(
                        "t2",
                        job {
                            begun += it.tool
                            awaitCancellation()
                        },
                        "bak",
                    )
                }
            withTimeout(10_000) { while (begun.isEmpty()) delay(5) }
            work.cancel()
            withTimeout(5_000) { work.join() }
            delay(200)
            assertEquals("no further step was asked", 1, bodies.size)
            assertTrue(java.io.File(tmp.root, "t2.jsonl").readText().contains("cancelled"))
        }

    @Test fun `a refused key ends the work with a reason and without the key`() =
        runBlocking {
            status = 401
            answers += """{"error":{"message":"bad key"}}"""
            val end = withTimeout(10_000) { desk.work("t3", job { BrainDid("NO_CHANGE", "") }, "bak") }
            assertFalse(end.ok)
            assertTrue(end.toString(), end.error.orEmpty().isNotBlank())
        }

    @Test fun `a shelf with everything near has no finder and knows no other tool`() {
        val shelf = ToolShelf(tools, tools.map { it.name }.toSet())
        assertEquals(2, shelf.cards.size)
        assertNull(shelf.meant(BrainCall("x", "file_delete", JsonObject(emptyMap()), true)))
        assertNull(shelf.meant(BrainCall("x", ToolShelf.RUN, JsonObject(mapOf("name" to JsonPrimitive("file_delete"))), true)))
    }
}
