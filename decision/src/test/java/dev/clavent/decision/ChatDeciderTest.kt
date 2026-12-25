package dev.clavent.decision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G1 verified ORTA O-10: the fixed 256-token reply budget truncated multi-question answers,
 * the JSON no longer parsed, and every screening decision was silently discarded.
 */
class ChatDeciderTest {
    private fun noul(id: String) = Noul(id, "Is $id true?", "yes", "no")

    private val choice = Choice("target", "Pick one", mapOf("send" to "send it", "back" to "go back"))

    @Test fun `the reply budget grows with the questions and options, capped`() {
        assertEquals(256, chatMaxTokens(listOf(noul("a"))))
        assertEquals(704, chatMaxTokens((1..12).map { noul("q$it") }))
        assertEquals(304, chatMaxTokens(listOf(Choice("c", "Pick", mapOf("a" to "", "b" to "", "d" to "", "e" to "")))))
        assertEquals(4096, chatMaxTokens((1..200).map { noul("q$it") }))
    }

    @Test fun `a truncated reply salvages the answers that completed`() {
        val questions = listOf(noul("a"), noul("b"), choice)
        val answers = parseChatAnswers("""{"a":0.8,"b":0.2,"target":{"send":0.7,"back":0.""", questions)
        assertEquals(NoulAnswer(0.8), answers?.get("a"))
        assertEquals(NoulAnswer(0.2), answers?.get("b"))
        assertEquals(ChoiceAnswer(mapOf("send" to 0.7)), answers?.get("target"))
    }

    @Test fun `salvage ignores out-of-range values and still needs one usable answer`() {
        assertNull(parseChatAnswers("""{"a":1.7,"b":""", listOf(noul("a"), noul("b"))))
        assertEquals(
            mapOf("b" to NoulAnswer(0.5)),
            parseChatAnswers("""{"a":1.7,"b":0.5""", listOf(noul("a"), noul("b"))),
        )
    }

    @Test fun `a Claude request carries no sampling settings and leaves room to think`() {
        val body = anthropicBody("claude-opus-5-6", "hi", 256)
        assertEquals(setOf("model", "max_tokens", "messages"), body.keys)
        assertTrue(body.getValue("max_tokens").toString().toInt() > 1024)
    }

    @Test fun `every provider branch budgets from the questions`() {
        val src = File("src/main/java/dev/clavent/decision/ChatDecider.kt").readText()
        assertEquals(1, Regex("chatMaxTokens\\(questions\\)").findAll(src).count())
        assertEquals(2, Regex("\"max_tokens\", maxTokens").findAll(src).count())
        assertEquals(1, Regex("\"max_output_tokens\", maxTokens").findAll(src).count())
    }
}
