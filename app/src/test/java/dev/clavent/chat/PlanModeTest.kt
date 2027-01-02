package dev.clavent.chat

import dev.clavent.engine.QuestionAnswer
import dev.clavent.engine.UserQuestions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E13: plan mode from the composer, and the plan review shows the plan. */
class PlanModeTest {
    @Test
    fun `an armed send enters plan mode with the engine's own command`() {
        assertEquals("/plan fix the alarm", PlanPrompt.wrap("fix the alarm", armed = true))
        assertEquals("fix the alarm", PlanPrompt.wrap("fix the alarm", armed = false))
        assertEquals("/compact", PlanPrompt.wrap("/compact", armed = true))
        assertEquals("  ", PlanPrompt.wrap("  ", armed = true))
    }

    @Test
    fun `the plan review question carries the plan and its kind`() {
        val p =
            Json.parseToJsonElement(
                """{"requestId":"r","sessionId":"s","questions":[{"id":"plan-review","header":"Plan review","question":"Approve this plan and leave plan mode?","detail":"# Plan\n1. a","options":[{"label":"Approve"},{"label":"Keep planning"}],"intent":{"kind":"plan-review","approve":"Approve","callId":"c"}}]}""",
            ) as JsonObject
        val q = UserQuestions.parse(p)!!.questions.single()
        assertEquals("# Plan\n1. a", q.detail)
        assertEquals("plan-review", q.kind)
        assertEquals("Approve", q.approve)
    }

    @Test
    fun `approve sends only the approve label, keep planning carries the note`() {
        val p =
            Json.parseToJsonElement(
                """{"requestId":"r","sessionId":"s","questions":[{"id":"plan-review","question":"?","detail":"# P","options":[{"label":"Approve"},{"label":"Keep planning"}],"intent":{"kind":"plan-review","approve":"Approve"}}]}""",
            ) as JsonObject
        val q = UserQuestions.parse(p)!!.questions.single()
        assertEquals(QuestionAnswer("plan-review", listOf("Approve"), null), PlanPrompt.review(q, approve = true, note = "ignored"))
        assertEquals(QuestionAnswer("plan-review", listOf("Keep planning"), "use the API"), PlanPrompt.review(q, approve = false, note = " use the API "))
        assertNull(PlanPrompt.review(q, approve = false, note = "").custom)
        assertNull(PlanPrompt.review(q, approve = true, note = "", edited = "# P").custom)
        assertEquals("# P2", PlanPrompt.review(q, approve = true, note = "", edited = " # P2 ").custom)
    }

    @Test
    fun `plan mode lines exist in both languages`() {
        listOf("values", "values-tr").forEach { d ->
            val all = File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }.joinToString { it.readText() }
            listOf("plus_plan_on", "plus_plan_off", "plan_strip", "plan_strip_off", "plan_review_approve", "plan_review_keep", "plan_review_title", "plan_review_edit", "plan_review_edited", "plan_offer", "plan_offer_yes").forEach {
                assertTrue("$d $it", all.contains("name=\"$it\""))
            }
        }
    }
}
