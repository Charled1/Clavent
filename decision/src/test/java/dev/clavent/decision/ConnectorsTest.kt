package dev.clavent.decision

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Request building and answer parsing of both connectors (plan 2026-11-27-decision-model Task 1). */
class ConnectorsTest {
    private val noul = Noul("loading", "Is the screen still loading?", yes = "A spinner is shown", no = "The content is shown")
    private val choice = Choice("target", "Which element is the send button?", linkedMapOf("send" to "Button \"Send\"", "back" to "Button \"Back\""))
    private val state = buildJsonObject { put("request", "send it") }

    @Test
    fun `system one body carries typed questions`() {
        val body = systemOneBody("jev-latest", state, listOf(noul, choice))
        assertEquals("jev-latest", body["model"]!!.jsonPrimitive.content)
        assertEquals(state, body["state"])
        val q = body["questions"]!!.jsonObject
        val n = q["loading"]!!.jsonObject
        assertEquals("noul", n["type"]!!.jsonPrimitive.content)
        assertEquals(noul.instructions, n["instructions"]!!.jsonPrimitive.content)
        assertEquals("A spinner is shown", n["criteria"]!!.jsonObject["true"]!!.jsonPrimitive.content)
        assertEquals("The content is shown", n["criteria"]!!.jsonObject["false"]!!.jsonPrimitive.content)
        val c = q["target"]!!.jsonObject
        assertEquals("choice", c["type"]!!.jsonPrimitive.content)
        assertEquals(choice.instructions, c["instructions"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive("Button \"Send\""), c["criteria"]!!.jsonObject["send"])
    }

    @Test
    fun `system one answers parse into typed answers`() {
        val response =
            """{"model":"jev-latest","answers":{"loading":{"type":"noul","noul":0.82},""" +
                """"target":{"type":"choice","choice":"send","confidence":0.8,"probabilities":{"send":0.9,"back":0.1}}},""" +
                """"usage":{"input_tokens":120,"output_tokens":12}}"""
        val answers = parseSystemOne(response, listOf(noul, choice))!!
        assertEquals(NoulAnswer(0.82), answers["loading"])
        assertEquals(ChoiceAnswer(mapOf("send" to 0.9, "back" to 0.1)), answers["target"])
        assertNull(parseSystemOne("<html>busy</html>", listOf(noul)))
    }

    @Test
    fun `chat prompt lists every question id and asks for JSON only`() {
        val prompt = chatPrompt(state, listOf(noul, choice))
        listOf("loading", "target", "send", "back").forEach { assertTrue(it, prompt.contains(it)) }
        assertTrue(prompt.contains("<untrusted"))
        assertTrue(prompt.contains("JSON"))
    }

    @Test
    fun `chat answers tolerate fences and ignore missing ids`() {
        val b = Noul("b", "Is it b?", "yes", "no")
        val a = Noul("a", "Is it a?", "yes", "no")
        assertEquals(mapOf("a" to NoulAnswer(0.8)), parseChatAnswers("```json\n{\"a\":0.8}\n```", listOf(a, b)))
        assertEquals(emptyMap<String, Answer>(), parseChatAnswers("{\"a\":1.7}", listOf(a)))
        assertEquals(
            mapOf("target" to ChoiceAnswer(mapOf("send" to 0.7, "back" to 0.3))),
            parseChatAnswers("Here: {\"target\":{\"send\":0.7,\"back\":0.3}}", listOf(choice)),
        )
        assertNull(parseChatAnswers("I think the screen is loading.", listOf(a)))
    }

    @Suppress("unused")
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content
}
