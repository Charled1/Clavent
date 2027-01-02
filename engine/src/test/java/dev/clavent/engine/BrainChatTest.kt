package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.brain.BrainDesk
import dev.clavent.brain.BrainNative
import dev.clavent.brain.ModelPlace
import dev.clavent.brain.SentFile
import dev.clavent.brain.SentFiles
import dev.clavent.brain.SentPicture
import dev.clavent.chat.DshEventMapper
import dev.clavent.chat.StreamEvent
import dev.clavent.engine.web.HttpServer
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Chats on the real brain, against a model that answers from a list. */
class BrainChatTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val answers = CopyOnWriteArrayList<String>()
    private val heard = CopyOnWriteArrayList<String>()

    @Volatile private var wait = 0L

    @Volatile private var beforeReply: (Int) -> Unit = {}
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                heard += String(x.requestBody.readBytes())
                beforeReply(heard.size)
                Thread.sleep(wait)
                val body = answers[heard.size - 1].toByteArray()
                x.sendResponseHeaders(if (String(body).startsWith("{\"error")) 503 else 200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
    private val desk = BrainDesk(scope) { BrainNative(File(tmp.root, "beyin"), it) }
    private val out = CopyOnWriteArrayList<Pair<String, JsonObject>>()
    private var keyed = true

    private var toolName = "task_list"
    private var riskForTest = Risk.READ
    private val tool =
        object : PhoneTool {
            override val name get() = toolName
            override val description = "the list"
            override val inputSchema = JsonObject(mapOf("type" to JsonPrimitive("object")))
            override val risk get() = riskForTest
            override val needsUnlock = false
            override val group = "test"

            override suspend fun execute(
                args: JsonObject,
                ctx: ToolContext,
            ) = error("only through the door")
        }

    private var toolResult: (JsonObject) -> ToolResult = { ToolResult("ok", Effect.NO_CHANGE) }
    private var asker: (suspend (QuestionRequest) -> List<QuestionAnswer>)? = null
    private var changeApproval: suspend (String, String) -> Boolean = { _, _ -> false }

    @Volatile private var coachEnabled = true
    private var atRead: suspend () -> Unit = {}
    private val reads = CopyOnWriteArrayList<JsonObject>()

    private fun chat(
        logged: Boolean = true,
        review: Boolean = false,
        research: Boolean = false,
    ) = BrainChat(
        File(tmp.root, "sohbet"),
        scope,
        { desk },
        { if (keyed) ModelPlace("openai-chat-completions", "http://127.0.0.1:${server.address.port}/v1", "k") else null },
        { DshRoute("openai", "m") },
        { listOf(tool) },
        { _, _, args ->
            atRead()
            reads.add(args)
            toolResult(args)
        },
        { "sys" },
        {
            listOfNotNull(
                if (research) SubagentTemplateDef("arastirmaci", "Research", "find", "Find it.") else null,
                if (review) SubagentTemplateDef("kanitci", "Auditor", "verify", "Verify.") else null,
                if (coachEnabled) SubagentTemplateDef("koc", "Coach", "splits goals", "Split it.", listOf("task_list")) else null,
                SubagentTemplateDef("yazar", "Writer", "writes", "Write it."),
            )
        },
        routeOf = { if (it == "kanitci") DshRoute("other", "reviewer") else null },
        allowReview = { review },
        approveChange = changeApproval,
        ask = asker,
        logged = { logged && it != "eski" },
        files = { _, loose ->
            SentFiles({ if (it == "a.jpg") SentFile("A picture.", listOf(SentPicture("image/jpeg", "FILE"))) else SentFile("words of b") }, loose = loose)
        },
        past = { if (it != "eski") emptyList() else listOf(true to "orada sordum", false to "orada söyledim") },
    ).also { it.attach { s, e -> out += s to e } }

    @Test fun privateProviderRemainsBoundAfterReopenAndFork() =
        runBlocking {
            toolName = "health_read"
            toolResult = { ToolResult("secret-observation", Effect.NO_CHANGE) }
            val first = chat()
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"h","function":{"name":"health_read","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += words("read")
            first.open("personal")
            first.prompt("personal", "read", null, emptyList())
            ends(1)
            assertEquals(1, reads.size)
            val next = chat()
            next.open("personal")
            next.prompt("personal", "repeat", DshRoute("elsewhere", "other"), emptyList())
            ends(2)
            assertEquals(2, heard.size)
            val routes = PrivateRoutes(File(tmp.root, "sohbet/.private-routes"))
            routes.inherit("personal", "branch")
            assertFalse(routes.allowed("branch", "elsewhere"))
            assertTrue(routes.allowed("branch", "openai"))
            assertFalse(File(tmp.root, "sohbet/.private-routes/session-personal").readText().contains("secret-observation"))
        }

    @Test fun explicitUsdCostReachesChatWithoutTreatingUnknownAsZero() =
        runBlocking {
            val c = chat()
            answers += words("priced").replace("{\"choices\":", "{\"usage\":{\"cost_usd\":0.125},\"choices\":")
            c.open("cost")
            c.prompt("cost", "test", null, emptyList())
            ends(1)
            val done = out.flatMap { (id, event) -> DshEventMapper.map(id, event) }.filterIsInstance<StreamEvent.Done>().single()
            assertEquals(0.125, done.costUsd!!, 0.00001)
        }

    @Test fun simpleTurnStaysAloneAndCompoundTurnUsesBothSpecialists() =
        runBlocking {
            val chat = chat(research = true)

            fun delegate(id: String) =
                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"helper_run","arguments":"{\"agent\":\"$id\",\"work\":\"part\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += listOf(words("simple"), delegate("arastirmaci"), words("sources found"), delegate("yazar"), words("report ready"), words("finished"))
            chat.open("one")
            chat.prompt("one", "write a note", null, emptyList())
            ends(1)
            assertTrue(chat.helpers("one").isEmpty())
            assertFalse("For independent parts" in heard.single())
            chat.open("two")
            chat.prompt("two", "research sources and write a report", null, emptyList())
            ends(2)
            assertTrue("For independent parts" in heard[1])
            assertTrue("Find it." in heard[2] && "Write it." in heard[4])
            assertEquals(setOf("Research", "Writer"), chat.helpers("two").map { it.name }.toSet())
            assertEquals(listOf("simple", "finished"), texts())
        }

    @Test fun independentReviewerSeesOnlyEvidenceAndCannotAct() =
        runBlocking {
            val chat = chat(review = true)
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"r1","function":{"name":"review_outcome","arguments":"{\"completed\":true,\"reason\":\"local-only claim of success\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += words("Reject because no action was verified.")
            answers += words("Not verified.")
            chat.open("review")
            chat.prompt("review", "hidden-123", null, emptyList())
            ends(1)
            assertEquals(3, heard.size)
            assertTrue("reviewer" in heard[1] && "unrated" in heard[1])
            assertFalse("hidden-123" in heard[1] || "task_list" in heard[1])
            assertFalse("local-only claim" in heard[1])
            assertTrue("local-only claim" in heard[2])
            assertTrue("Completion unsupported" in heard[2] && "Reject because" in heard[2])
            assertTrue(reads.isEmpty())
        }

    private fun words(text: String) = """data: {"choices":[{"delta":{"content":"$text"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"

    private suspend fun ends(n: Int) = withTimeout(10_000) { while (out.count { it.second.kind() == "turn/end" } < n) delay(10) }

    private fun JsonObject.kind() = (this["type"] as JsonPrimitive).content

    private fun texts() = out.flatMap { (s, e) -> DshEventMapper.map(s, e) }.filterIsInstance<StreamEvent.Text>().map { it.text }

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

    private fun calls(
        name: String,
        args: String,
    ) {
        answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"p${answers.size}","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
    }

    private fun planEvents() = out.flatMap { (s, e) -> DshEventMapper.map(s, e) }.filterIsInstance<StreamEvent.PlanMode>().map { it.active }

    @Test fun `plan mode changes nothing before the user agrees, and then follows the plan as the user left it`() =
        runBlocking {
            riskForTest = Risk.WRITE
            val shown = mutableListOf<UserQuestion>()
            val replies = ArrayDeque(listOf(QuestionAnswer("plan-review", listOf("Keep planning"), "blue please"), QuestionAnswer("plan-review", listOf("Approve"), "1. paint it BLUE")))
            asker = {
                shown += it.questions
                listOf(replies.removeFirst())
            }
            calls("task_list", "{}")
            calls("helper_run", """{"agent":"koc","work":"do it"}""")
            calls("give_plan", """{"plan":"1. paint it red"}""")
            calls("give_plan", """{"plan":"1. paint it blue"}""")
            calls("task_list", """{"now":"yes"}""")
            answers += words("done")
            val c = chat()
            c.open("s1")
            c.prompt("s1", "/plan paint the door", null, emptyList())
            ends(1)
            assertTrue("PLAN MODE" in heard[0] && "give_plan" in heard[0] && "/plan paint" !in heard[0])
            assertTrue("You are planning" in heard[1] && "You are planning" in heard[2])
            assertEquals(listOf("1. paint it red", "1. paint it blue"), shown.map { it.detail })
            assertTrue(shown.all { it.kind == "plan-review" && it.approve == "Approve" })
            assertTrue("blue please" in heard[3] && "1. paint it BLUE" in heard[4])
            assertEquals(listOf("""{"now":"yes"}"""), reads.map { it.toString() })
            assertEquals(listOf(true, false), planEvents())
            assertEquals(listOf("1. paint it BLUE", "done"), texts())
            answers += words("plain")
            c.prompt("s1", "and now", null, emptyList())
            ends(2)
            assertFalse("PLAN MODE" in heard.last())
        }

    @Test fun `plan mode lets reading through, outlives a restart and is left without a model`() =
        runBlocking {
            asker = { listOf(QuestionAnswer("plan-review", emptyList(), null)) }
            calls("task_list", "{}")
            calls("give_plan", """{"plan":"1. a"}""")
            answers += words("waiting")
            val first = chat()
            first.open("s1")
            first.prompt("s1", "/plan look", null, emptyList())
            ends(1)
            assertEquals(1, reads.size)
            assertTrue("has not decided" in heard[2])
            riskForTest = Risk.WRITE
            calls("task_list", "{}")
            answers += words("still planning")
            val again = chat()
            again.open("s1")
            again.prompt("s1", "more", null, emptyList())
            ends(2)
            assertEquals(1, reads.size)
            val asked = heard.size
            again.prompt("s1", "/plan off", null, emptyList())
            ends(3)
            assertEquals(asked, heard.size)
            assertEquals(listOf(true, false), planEvents())
            calls("task_list", "{}")
            answers += words("free")
            again.prompt("s1", "go", null, emptyList())
            ends(4)
            assertEquals(2, reads.size)
        }

    @Test fun blockedSecondStepKeepsFirstAndRequiresFreshApproval() =
        runBlocking {
            fun action(
                name: String,
                args: String,
            ) {
                answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c${answers.size}","function":{"name":"$name","arguments":${JsonPrimitive(args)}}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            }

            fun plan(second: String) =
                action("todo_write", """{"todos":[{"content":"Collect","status":"completed"},{"content":"$second","status":"in_progress"},{"content":"Report","status":"pending"}]}""")
            val approvals = mutableListOf<String>()
            changeApproval = { name, step ->
                approvals += "$name $step"
                false
            }
            toolResult = { ToolResult("source unavailable", Effect.FAILED) }
            plan("Check source")
            action("task_list", """{"source":"original"}""")
            action("task_list", """{"source":"premature"}""")
            plan("Check archive")
            action("task_list", """{"source":"archive"}""")
            answers += words("waiting")
            val c = chat()
            c.open("s1")
            c.prompt("s1", "three steps", null, emptyList())
            ends(1)
            val steps = out.flatMap { (id, event) -> DshEventMapper.map(id, event) }.filterIsInstance<StreamEvent.Steps>()
            assertEquals(3, steps.size)
            assertTrue(steps.all { it.done == 1 && it.total == 3 && it.items.first().text == "Collect" })
            assertTrue(steps[1].replanning)
            assertEquals(1, steps.last().revision)
            assertEquals("Check archive", steps.last().items[1].text)
            assertTrue("Call todo_write" in heard[2])
            assertEquals(listOf("task_list Check archive"), approvals)
            assertEquals(1, reads.size)
            assertTrue("The revised action was not approved" in heard.last())
        }

    @Test fun correctionDuringToolReachesNextStepOnceAndSkipsOldCalls() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            atRead = {
                started.complete(Unit)
                finish.await()
            }
            // Two writes to the same resource are serialised. Only the first may reach the host.
            riskForTest = Risk.WRITE
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"r1","function":{"name":"task_list","arguments":"{}"}},{"index":1,"id":"r2","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += words("corrected")
            answers += words("later")
            val c = chat()
            c.open("s1")
            val initial = c.prompt("s1", "original", null, emptyList())
            withTimeout(5000) { started.await() }
            val correction = c.prompt("s1", "target-two", null, emptyList())
            val removed = c.prompt("s1", "removed-request", null, emptyList())
            c.remove("s1", removed)
            finish.complete(Unit)
            ends(1)
            assertEquals(2, heard.size)
            assertTrue("ok" in heard[1] && "target-two" in heard[1])
            assertTrue("This call did not start" in heard[1])
            assertFalse("removed-request" in heard[1])
            assertEquals(1, Regex("target-two").findAll(heard[1]).count())
            assertEquals(listOf(initial, correction), out.filter { it.second.kind() == "user/message" }.map { ((it.second["data"] as JsonObject)["id"] as JsonPrimitive).content })
            assertEquals(1, out.count { it.second.kind() == "turn/start" })
            c.prompt("s1", "follow-up", null, emptyList())
            ends(2)
            assertEquals(listOf("corrected", "later"), texts())
            assertEquals(1, Regex("target-two").findAll(heard[2]).count())
            assertEquals(1, reads.size)
        }

    @Test fun correctionWhileModelDecidesDiscardsStaleToolResponse() =
        runBlocking {
            val deciding = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            beforeReply = { n ->
                if (n == 2) {
                    deciding.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            for (id in listOf("first", "stale")) {
                answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$id","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            }
            answers += words("adjusted")
            val c = chat()
            c.open("s1")
            c.prompt("s1", "original", null, emptyList())
            try {
                withTimeout(5000) { deciding.await() }
                c.prompt("s1", "new-direction", null, emptyList())
                c.prompt("s1", "another-detail", null, emptyList())
            } finally {
                release.countDown()
            }
            ends(1)
            assertEquals(1, reads.size)
            assertEquals(3, heard.size)
            assertTrue(heard[2].indexOf("new-direction") in 0 until heard[2].indexOf("another-detail"))
            assertFalse("stale" in heard[2])
            assertEquals(listOf("adjusted"), texts())
            assertEquals(1, out.count { it.second.kind() == "turn/start" })
        }

    @Test fun actualReadLeavesARecoverableSnapshotOnlyWhileRunning() =
        runBlocking {
            val route = DshRoute("openai", "m")
            val snapshot = tmp.newFolder("snapshot")
            atRead = {
                File(tmp.root, "read-recovery/s1").copyTo(File(snapshot, "read-recovery/s1"))
                File(tmp.root, "beyin/s1.jsonl").copyTo(File(snapshot, "beyin/s1.jsonl"))
            }
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"r1","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += words("done")
            val c = chat()
            c.open("s1")
            val message = c.prompt("s1", "list", route, emptyList())
            ends(1)
            assertEquals(1, reads.size)
            assertFalse(File(tmp.root, "read-recovery/s1").exists())
            assertTrue(ReadRecovery(snapshot).take("s1", message, route) != null)
        }

    @Test fun sequentialReadsResumeOnlyTheLastCallAndRejectMixedTurns() =
        runBlocking {
            val route = DshRoute("openai", "m")
            val log = File(tmp.newFolder("beyin"), "s1.jsonl")
            val args = JsonObject(mapOf("id" to JsonPrimitive("two")))
            val recovery = ReadRecovery(tmp.root)
            val ticket = File(tmp.root, "read-recovery/s1")
            val call = BrainCall("last", "task_list", args, false)
            val snapshot = recovery.during("s1", "m1", route, call) { ticket.readText() }
            ticket.writeText(snapshot)
            val first = """{"callId":"first","tool":"task_list","class":"read","arguments":{"id":"one"}}"""
            val last = """{"callId":"last","tool":"task_list","class":"read","arguments":$args}"""
            val journal =
                """
                {"seq":1,"type":"session/created","turnId":null,"data":{}}
                {"seq":2,"type":"turn/started","turnId":"t","data":{"clientMessageId":"m1","input":"list"}}
                {"seq":3,"type":"message/completed","turnId":"t","data":{"text":"","calls":[$first]}}
                {"seq":4,"type":"call/started","turnId":"t","data":$first}
                {"seq":5,"type":"call/ended","turnId":"t","data":{"callId":"first","effect":"NO_CHANGE","output":"kept"}}
                {"seq":6,"type":"message/completed","turnId":"t","data":{"text":"","calls":[$last]}}
                {"seq":7,"type":"call/started","turnId":"t","data":$last}
                {"seq":8,"type":"call/ended","turnId":"t","data":{"callId":"last","effect":"NO_CHANGE","error":"INTERRUPTED"}}
                {"seq":9,"type":"turn/ended","turnId":"t","data":{"reason":"interrupted"}}
                """.trimIndent() + "\n"
            for (bad in listOf(journal.replaceFirst("read", "write"), journal.replaceFirst("NO_CHANGE", "UNKNOWN"), journal.replace("[$first]", "[$first,$last]"))) {
                log.writeText(bad)
                assertEquals(null, recovery.take("s1", "m1", route))
            }
            log.writeText(journal)
            val mode = checkNotNull(recovery.take("s1", "m1", route))
            answers += words("finished")
            val c = chat()
            c.open("s1")
            c.prompt("s1", "[DSH] Continue", route, emptyList(), mode)
            ends(1)
            assertEquals(listOf(args), reads)
            assertTrue("kept" in heard.single())
        }

    @Test fun interruptedReadIsBoundToItsMessageAndModelAndRunsOnce() =
        runBlocking {
            val route = DshRoute("openai", "m")
            val args = JsonObject(mapOf("id" to JsonPrimitive("one")))
            val call = BrainCall("old", "task_list", args, false)
            val log = File(tmp.newFolder("beyin"), "s1.jsonl")
            val entry = """{"callId":"old","tool":"task_list","class":"read","arguments":$args}"""
            val journal =
                """
                {"seq":1,"type":"session/created","turnId":null,"data":{}}
                {"seq":2,"type":"turn/started","turnId":"t","data":{"clientMessageId":"m1","input":"list"}}
                {"seq":3,"type":"message/completed","turnId":"t","data":{"text":"","calls":[$entry]}}
                {"seq":4,"type":"call/started","turnId":"t","data":$entry}
                """.trimIndent() + "\n"
            val recovery = ReadRecovery(tmp.root)
            val ticket = File(tmp.root, "read-recovery/s1")
            val snapshot = recovery.during("s1", "m1", route, call) { ticket.readText() }
            assertFalse(ticket.exists())
            ticket.writeText(snapshot)
            log.writeText(journal.replace("read", "write"))
            assertEquals(null, recovery.take("s1", "m1", route))
            log.writeText(journal)
            assertEquals(null, recovery.take("s1", "m2", route))
            assertEquals(null, recovery.take("s1", "m1", route.copy(model = "other")))
            val mode = checkNotNull(recovery.take("s1", "m1", route))
            assertEquals(null, recovery.take("s1", "m1", route))
            answers += words("finished")
            val c = chat()
            c.open("s1")
            c.prompt("s1", "[DSH] Continue", route, emptyList(), mode)
            ends(1)
            assertEquals(listOf(args), reads)
            assertEquals(listOf("finished"), texts())
            assertEquals(1, heard.size)
        }

    @Test fun `a busy model is asked again and the chat says so`() =
        runBlocking {
            val c = chat()
            answers += listOf("""{"error":{"message":"This model is currently experiencing high demand."}}""", words("geldim"))
            c.open("s9")
            c.prompt("s9", "selam", null, emptyList())
            ends(1)
            assertEquals(listOf(StreamEvent.Retrying(2, 4)), out.flatMap { (s, e) -> DshEventMapper.map(s, e) }.filterIsInstance<StreamEvent.Retrying>())
            assertEquals(listOf("geldim"), texts())
        }

    @Test fun `a chat goes on, a message sent meanwhile is the next turn, a removed one is not`() =
        runBlocking {
            val c = chat()
            answers += listOf(words("bir"), words("iki"))
            wait = 200
            c.open("s1")
            val a = c.prompt("s1", "ilk", null, emptyList())
            val b = c.prompt("s1", "ikinci", null, emptyList())
            c.remove("s1", c.prompt("s1", "vazgeçtim", null, emptyList()))
            ends(2)
            delay(100)
            assertEquals(listOf("bir", "iki"), texts())
            assertEquals(listOf(a, b), out.filter { it.second.kind() == "user/message" }.map { ((it.second["data"] as JsonObject)["id"] as JsonPrimitive).content })
            assertTrue("the second turn knows the first", "ilk" in heard[1] && "bir" in heard[1])
            assertEquals("events are numbered in order", out.indices.map { it.toLong() }, out.map { (it.second["seq"] as JsonPrimitive).content.toLong() })
        }

    @Test fun oldConversationIsImportedOnce() =
        runBlocking {
            val c = chat()
            answers += words("bir")
            c.open("eski")
            c.open("eski")
            c.prompt("eski", "yeniden", null, emptyList())
            ends(1)
            assertTrue("orada sordum" in heard.single() && "orada söyledim" in heard.single())
            assertEquals(1, "orada sordum".toRegex().findAll(heard.single()).count())
        }

    @Test fun `pictures and files go with the message on the brain`() =
        runBlocking {
            val c = chat()
            answers += listOf(words("gördüm"), words("tamam"))
            c.open("s1")
            c.prompt("s1", "bak\n\n[Ek: /x/uploads/a.jpg]\n[Ek: /x/uploads/b.txt]", null, listOf("image/jpeg" to "COPY"))
            ends(1)
            assertTrue("data:image/jpeg;base64,FILE" in heard[0] && "words of b" in heard[0])
            assertFalse("the file, not its copy too", "COPY" in heard[0])
            c.prompt("s1", "ekrana bak", null, listOf("image/png" to "SCREEN"))
            ends(2)
            assertTrue("a look at the screen goes along, the files stay in view", "SCREEN" in heard[1] && "FILE" in heard[1])
        }

    @Test fun `a branch knows only what came before it, also after a restart`() =
        runBlocking {
            answers += listOf(words("bir"), words("iki"), words("dal"))
            val c = chat()
            c.open("s1")
            c.prompt("s1", "ilk", null, emptyList())
            ends(1)
            val second = c.prompt("s1", "sır", null, emptyList())
            ends(2)
            val again = chat()
            val taken = again.fork("s1", "s2", second)
            assertEquals("everything up to the end of the first turn", out.indexOfFirst { it.second.kind() == "user/message" && "sır" in it.second.toString() } - 1, taken)
            again.open("s2")
            again.prompt("s2", "başka", null, emptyList())
            ends(3)
            assertTrue("ilk" in heard[2] && "bir" in heard[2])
            assertFalse("sır" in heard[2])
            assertFalse("the user sees only their own words", "ilk" in out.last { it.second.kind() == "user/message" }.second.toString())
        }

    @Test fun `a chat moved to another phone still knows what was said`() =
        runBlocking {
            answers += listOf(words("bir"), words("iki"))
            chat().run {
                open("s1")
                prompt("s1", "ilk", null, emptyList())
            }
            ends(1)
            val moved = chat(logged = false)
            moved.open("s1")
            moved.prompt("s1", "ikinci", null, emptyList())
            ends(2)
            assertTrue("User: ilk" in heard[1] && "Clavent: bir" in heard[1])
        }

    @Test fun `stop ends the turn and the chat goes on after it`() =
        runBlocking {
            val c = chat()
            answers += listOf(words("geç"), words("sonra"))
            wait = 1_500
            c.open("s1")
            c.prompt("s1", "uzun", null, emptyList())
            withTimeout(5_000) { while (heard.isEmpty()) delay(10) }
            c.stopAll()
            wait = 0
            c.prompt("s1", "devam", null, emptyList())
            withTimeout(5_000) { while ("sonra" !in texts()) delay(10) }
            assertFalse("geç" in texts())
        }

    @Test fun `an agent of the crew works with its own tools and reports back`() =
        runBlocking {
            val c = chat()
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"h1","function":{"name":"helper_run","arguments":"{\"agent\":\"yazar\",\"work\":\"şiir\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += listOf(words("rapor"), words("tamam"))
            c.open("s1")
            c.prompt("s1", "yazdır", null, emptyList())
            ends(1)
            assertEquals("the helper's words are not the chat's", listOf("tamam"), texts())
            assertTrue("Write it." in heard[1] && "şiir" in heard[1] && "yazdır" !in heard[1])
            assertFalse("only its own tools, and no helpers", "task_list" in heard[1] || "helper_run" in heard[1])
            assertTrue("rapor" in heard[2])
            assertEquals(listOf("Writer" to false), c.helpers("s1").map { it.name to it.running })
        }

    @Test fun pausingAnAgentWhileTheModelRepliesPreventsItsToolFromRunning() =
        runBlocking {
            val chat = chat()
            beforeReply = { if (it == 2) coachEnabled = false }
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"h1","function":{"name":"helper_run","arguments":"{\"agent\":\"koc\",\"work\":\"şiir\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"late","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            answers += listOf(words("done"), words("done"))
            chat.open("paused")
            chat.prompt("paused", "delegate", null, emptyList())
            ends(1)
            assertFalse(coachEnabled)
            assertTrue(reads.isEmpty())
            assertFalse(chat.helpers("paused").single().running)
        }

    @Test fun stopCancelsLoopingHelperAndQueuedTurn() =
        runBlocking {
            val chat = chat()
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"h1","function":{"name":"helper_run","arguments":"{\"agent\":\"koc\",\"work\":\"şiir\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            repeat(30) { i ->
                answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"repeat$i","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            }
            wait = 60
            chat.open("loop")
            chat.prompt("loop", "delegate", null, emptyList())
            chat.prompt("loop", "queued", null, emptyList())
            withTimeout(10_000) { while (heard.size < 5) delay(5) }
            assertTrue(chat.helpers("loop").single().running)
            chat.stopAll()
            withTimeout(5_000) { while (chat.helpers("loop").any { it.running }) delay(5) }
            val stoppedAt = heard.size
            delay(400)
            assertEquals(stoppedAt, heard.size)
            assertEquals(1, out.count { it.second.kind() == "user/message" })
        }

    @Test fun missingKeyEndsWithoutModelRequest() =
        runBlocking {
            keyed = false
            val c = chat()
            c.open("s1")
            c.prompt("s1", "hello", null, emptyList())
            ends(1)
            assertTrue("NO_KEY" in out.last().second.toString())
            assertTrue(heard.isEmpty())
        }

    @Test fun `the stop ends a loop and the agents in it`() =
        runBlocking {
            val c = chat()
            wait = 5
            answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"h1","function":{"name":"helper_run","arguments":"{\"agent\":\"koc\",\"work\":\"döngü\"}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            repeat(400) {
                answers += """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"t$it","function":{"name":"task_list","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""" + "\n\ndata: [DONE]\n\n"
            }
            c.prompt("s1", "yaptır", null, emptyList())
            withTimeout(60_000) { while (heard.size < 60) delay(5) }
            assertTrue(c.helpers("s1").single().running)
            c.stop("s1")
            delay(300)
            val then = heard.size
            delay(500)
            assertEquals("nothing asks the model any more", then, heard.size)
            assertFalse(c.helpers("s1").single().running)
        }
}
