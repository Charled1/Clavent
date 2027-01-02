package dev.clavent.tools.own

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** ADR-0109: what leaves the box. The code itself is played by a lambda; engine/test runs the real JavaScript. */
class OwnToolRunnerTest {
    @get:Rule val temp = TemporaryFolder()

    private val store by lazy { OwnToolStore(temp.root) { 1_000 } }
    private val phone = Phone()

    /** Answers every call, and remembers it with the tool it came from. */
    private class Phone : OwnPhone {
        val calls = mutableListOf<Pair<String, String?>>()
        var answer: (String) -> ToolResult = { ToolResult(untrusted("x", "plain text"), if (it in OwnToolRules.WRITES) Effect.CHANGED else Effect.NO_CHANGE) }

        override fun risk(tool: String): Risk? =
            when (tool) {
                "sms_send" -> Risk.DANGEROUS
                "gone" -> null
                in OwnToolRules.WRITES -> Risk.WRITE
                else -> Risk.READ
            }

        override suspend fun call(
            tool: String,
            args: JsonObject,
        ): ToolResult {
            calls += tool to currentCoroutineContext()[TaskCalls.OwnTool]?.id
            return answer(tool)
        }
    }

    private fun runner(
        limitMs: Long = 5_000,
        code: suspend (OwnJob, suspend (OwnAsk) -> OwnAnswer) -> OwnEnd,
    ) = OwnToolRunner(
        store,
        object : OwnSandbox {
            override suspend fun run(
                job: OwnJob,
                ask: suspend (OwnAsk) -> OwnAnswer,
            ) = code(job, ask)
        },
        phone,
        limitMs = limitMs,
    )

    private val none = JsonObject(emptyMap())
    private val fine = OwnEnd.Done(JsonPrimitive("ok"))
    private val writer = ownTool(code = "run calendar_events budget_add", may = listOf("calendar_events", "budget_add"))

    private fun live(tool: OwnTool): OwnTool {
        check(store.propose(tool) == null) { "not kept" }
        store.approve(tool.id, tool.mark)
        return store.find(tool.id)!!.live!!
    }

    @Test fun `it reads as itself, without the wrapper, and writes only once the result is accepted`() =
        runBlocking {
            val tool = live(writer)
            val outcome =
                runner { _, ask ->
                    assertEquals("plain text", ask(OwnAsk(false, "calendar_events", none)).text)
                    ask(OwnAsk(true, "budget_add", none))
                    assertEquals(listOf("calendar_events" to "toplam"), phone.calls)
                    fine
                }.run(tool, none)
            assertTrue(outcome.ok)
            assertEquals(listOf("budget_add"), outcome.wrote)
            assertEquals(listOf("calendar_events" to "toplam", "budget_add" to "toplam"), phone.calls)
            assertTrue(store.find("toplam")!!.runs.single().ok)
        }

    @Test fun `a result its own check refused writes nothing and gives no result`() =
        runBlocking {
            val outcome =
                runner { _, ask ->
                    ask(OwnAsk(true, "budget_add", none))
                    OwnEnd.Failed("the shares make 641, the receipt says 642")
                }.run(live(writer), none)
            assertNull(outcome.output)
            assertEquals("the shares make 641, the receipt says 642", outcome.why)
            assertTrue(phone.calls.isEmpty())
            assertFalse(store.find("toplam")!!.runs.single().ok)
        }

    @Test fun `one step outside the approved list ends it with nothing written, also when the code goes on`() =
        runBlocking {
            for (ask in listOf(OwnAsk(false, "sms_read", none), OwnAsk(true, "sms_send", none), OwnAsk(true, "calendar_events", none), OwnAsk(false, "budget_add", none))) {
                val outcome =
                    runner { _, out ->
                        assertNull(out(ask).text)
                        out(OwnAsk(true, "budget_add", none))
                        fine
                    }.run(store.find("toplam")?.live ?: live(writer), none)
                assertNull(outcome.output)
                assertTrue(outcome.why, outcome.why.contains("not on its approved list"))
            }
            assertTrue(phone.calls.isEmpty())
        }

    @Test fun `it cannot flood the phone, ask for a dry run or run without an end`() =
        runBlocking {
            val tool = live(writer)
            assertTrue(runner { _, ask -> fine.also { repeat(21) { ask(OwnAsk(false, "calendar_events", none)) } } }.run(tool, none).why.contains("more than 20 times"))
            assertEquals(20, phone.calls.size)
            phone.calls.clear()
            assertTrue(runner { _, ask -> fine.also { repeat(6) { ask(OwnAsk(true, "budget_add", none)) } } }.run(tool, none).why.contains("more than 5 records"))
            val dry = buildJsonObject { put("dry_run", true) }
            assertTrue(runner { _, ask -> fine.also { ask(OwnAsk(true, "budget_add", dry)) } }.run(tool, none).why.contains("dry run"))
            assertTrue(runner(limitMs = 50) { _, _ -> awaitCancellation() }.run(tool, none).why.contains("did not finish"))
            assertTrue(phone.calls.isEmpty())
        }

    @Test fun `a record that fails is said together with the ones already made`() =
        runBlocking {
            var n = 0
            phone.answer = { ToolResult("the budget is locked", if (n++ == 0) Effect.CHANGED else Effect.FAILED) }
            val outcome = runner { _, ask -> fine.also { repeat(3) { ask(OwnAsk(true, "budget_add", none)) } } }.run(live(writer), none)
            assertNull(outcome.output)
            assertEquals(listOf("budget_add"), outcome.wrote)
            assertEquals(2, phone.calls.size)
            assertTrue(outcome.why.contains("the budget is locked"))
        }

    @Test fun `a trial never touches the phone`() =
        runBlocking {
            val tries =
                runner { _, ask ->
                    val read = ask(OwnAsk(false, "calendar_events", none))
                    ask(OwnAsk(true, "budget_add", none))
                    if (read.text == "a day") fine else OwnEnd.Failed(read.why)
                }.tryOut(
                    writer.copy(inputs = emptyList()),
                    listOf(OwnSample("good", none, mapOf("calendar_events" to "a day")), OwnSample("no answer", none), OwnSample("odd", buildJsonObject { put("x", 1) })),
                )
            assertEquals(listOf(true, false, false), tries.map { it.ok })
            assertTrue(phone.calls.isEmpty())
            assertTrue(store.all().isEmpty())
        }

    private fun tools(code: suspend (OwnJob, suspend (OwnAsk) -> OwnAnswer) -> OwnEnd) = ownTools(store, runner(code = code)).associateBy { it.name }

    private object NoCards : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("no card expected")
    }

    private fun PhoneTool.say(json: String): ToolResult = runBlocking { execute(Json.parseToJsonElement(json) as JsonObject, NoCards) }

    private fun proposal(samples: Int) =
        """{"id":"toplam","name":"Toplam","about":"İki sayıyı toplar.","inputs":[{"name":"a","about":"first","type":"number"}],"may":[],
           "code":"async function run(input) { return input.a }","check":"function check() { return true }",
           "samples":[${(1..samples).joinToString(",") { """{"name":"iş $it","input":{"a":$it}}""" }}]}"""

    @Test fun `a proposal waits for the user and cannot be called before the yes`() {
        val tools = tools { _, _ -> fine }
        val call = """{"id":"toplam","input":{"a":2}}"""
        assertEquals(Effect.FAILED, tools.getValue("own_tool_call").say(call).effect)
        assertTrue(tools.getValue("own_tool_propose").say(proposal(3)).text.contains("5 to 10 samples"))
        val told = tools.getValue("own_tool_propose").say(proposal(5))
        assertEquals(told.text, Effect.CHANGED, told.effect)
        assertTrue(told.text, told.text.contains("\"Toplam\" (id toplam) now waits for the user's approval"))
        assertEquals(Effect.NEEDS_USER, tools.getValue("own_tool_call").say(call).effect)
        assertTrue(tools.getValue("own_tool_list").say("{}").text.contains("waits for the user's approval, not usable yet"))
        store.approve("toplam", store.find("toplam")!!.waiting!!.mark)
        val result = tools.getValue("own_tool_call").say(call)
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text, result.text.contains("<untrusted") && result.text.contains("its own check held"))
        assertTrue(tools.getValue("own_tool_call").say("""{"id":"toplam","input":{"b":2}}""").text.contains("no input 'b'"))
        store.setOn("toplam", false)
        assertTrue(tools.getValue("own_tool_call").say(call).text.contains("switched 'toplam' off"))
    }

    @Test fun `one failed trial and nothing reaches the user`() {
        val tools = tools { job, _ -> if (job.input["a"].toString() == "4") OwnEnd.Failed("does not add up") else fine }
        val told = tools.getValue("own_tool_propose").say(proposal(6))
        assertEquals(Effect.FAILED, told.effect)
        assertTrue(told.text, told.text.contains("1 of 6 samples failed") && told.text.contains("iş 4: does not add up"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun repairMustPassOldAndNewExamplesBeforeReview() {
        var broken = false
        val tool =
            tools { job, _ ->
                if (broken && job.input["a"].toString() == "4") OwnEnd.Failed("old input failed") else fine
            }.getValue("own_tool_propose")
        assertEquals(Effect.CHANGED, tool.say(proposal(5)).effect)
        store.approve("toplam", store.find("toplam")!!.waiting!!.mark)
        val old = store.find("toplam")!!.live!!
        val repair = proposal(5).replace("return input.a", "return Number(input.a)").replace(":4}", ":42}")
        broken = true
        assertEquals(Effect.FAILED, tool.say(repair).effect)
        assertNull(store.find("toplam")!!.waiting)
        assertEquals(old, store.find("toplam")!!.live)
        broken = false
        assertEquals(Effect.CHANGED, tool.say(repair).effect)
        assertEquals(6, store.find("toplam")!!.waiting!!.tries.size)
        assertEquals(old, store.find("toplam")!!.live)
        assertTrue(phone.calls.isEmpty())
    }
}
