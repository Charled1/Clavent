package dev.clavent.engine

import dev.clavent.brain.BrainCall
import dev.clavent.brain.BrainDid
import dev.clavent.brain.BrainEnd
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A turn's own tools and what it leaves in the books. */
class TurnWorkTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_800_000_000_000L
    private val books by lazy { AgentBooks(tmp.root, mapOf("whatsapp.md" to "Open the chat first."), "1") { clock } }
    private val shown = mutableListOf<JsonObject>()
    private var next = ToolResult("ok", Effect.NO_CHANGE)

    private fun turn(
        request: String = "Ayşe'ye WhatsApp'tan yaz",
        ask: (suspend (QuestionRequest) -> List<QuestionAnswer>)? = null,
    ) = TurnWork("s1", "chat", DshRoute("p", "m"), request, books, has = { true }, reads = { it.startsWith("read") }, emit = { shown += it }, ask = ask) { next }

    private fun TurnWork.go(
        tool: String,
        args: String = "{}",
        gives: ToolResult = ToolResult("ok", Effect.NO_CHANGE),
    ): BrainDid =
        runBlocking {
            next = gives
            clock += 1_000
            did(BrainCall("c", tool, Json.parseToJsonElement(args) as JsonObject, false))
        }

    private fun diary() = File(tmp.root, "performance.jsonl").readLines().map { Json.parseToJsonElement(it) as JsonObject }

    private fun JsonObject.at(name: String) = (get(name) as? JsonPrimitive)?.content

    private val fine = BrainEnd("completed", "bitti", 0, null)

    @Test fun `done is refused until the effect was looked at`() {
        val t = turn()
        t.go("message_send", gives = ToolResult("sent?", Effect.UNKNOWN))
        assertEquals("FAILED", t.go("task_done", """{"summary":"yazdım"}""").effect)
        t.go("read_screen")
        assertEquals("NO_CHANGE", t.go("task_done", """{"summary":"yazdım, ekranda gördüm"}""").effect)
        t.end(fine)
        assertEquals("ok", diary().last().at("outcome"))
    }

    @Test fun `what stays unconfirmed is said and written down`() {
        val t = turn()
        t.go("message_send", gives = ToolResult("sent?", Effect.UNKNOWN))
        assertTrue("say plainly" in t.go("task_done", """{"summary":"yazdım","unconfirmed":"gittiği görülmedi"}""").output)
        t.end(fine)
        assertEquals("doubt", diary().last().at("outcome"))
    }

    @Test fun `an open list keeps the work open, and the user sees the list`() {
        val t = turn()
        t.go("todo_write", """{"todos":[{"content":"bir","status":"completed"},{"content":"iki","status":"pending"}]}""")
        assertEquals("todo/write", shown.single().at("type"))
        assertEquals("FAILED", t.go("task_done", """{"summary":"oldu"}""").effect)
        t.go("todo_write", """{"todos":[{"content":"bir","status":"completed"},{"content":"iki","status":"completed"}]}""")
        assertEquals("NO_CHANGE", t.go("task_done", """{"summary":"oldu"}""").effect)
    }

    @Test fun `what is missing goes into the book of gaps`() {
        val t = turn("biletimi e-postada bul")
        t.go("read_mail", gives = ToolResult("no", Effect.FAILED))
        val said = t.go("task_abort", """{"reason":"izin yok","gap":{"work":"E-postada bilet bulma","needs":"tool","missing":"Posta aranamıyor"}}""")
        assertTrue(said.output, "E-postada bilet bulma" in said.output)
        t.end(fine)
        assertEquals("gave_up", diary().last().at("why"))
        assertTrue("E-postada bilet bulma" in File(tmp.root, "gaps.json").readText())
    }

    @Test fun `a repeat is counted and holds nothing back`() {
        val t = turn()
        repeat(50) { assertEquals("NO_CHANGE", t.go("read_screen").effect) }
        t.end(null)
        assertEquals("49", diary().last().at("repeated"))
        assertEquals("stopped", diary().last().at("why"))
    }

    @Test fun `a question reaches the user and the answer the model`() {
        val t = turn(ask = { q -> listOf(QuestionAnswer(q.questions.single().id, listOf("Yarın"), null)) })
        val said = t.go("ask_user_question", """{"questions":[{"question":"Ne zaman?","options":[{"label":"Bugün"},{"label":"Yarın"}]}]}""")
        assertTrue(said.output, "Ne zaman?\n-> Yarın" in said.output)
        assertFalse("nobody to ask, no such tool", turn().cards.any { it.name == "ask_user_question" })
    }

    @Test fun `an app's notes come once in a chat`() {
        val told = mutableSetOf<String>()
        assertTrue("Open the chat first." in turn().before(told))
        assertEquals("", turn().before(told))
    }
}
