package dev.clavent.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP 3b-2: a model added to a role is tried with one cheap tool call that takes no parameters. The test
 * passes only when the provider answers with an actual tool call; the failure kinds name the short reason the
 * role card shows (no tool support, auth, quota, timeout, ...). Keys never appear in a result.
 */
class ModelRoleToolTest {
    @Test fun `chat tool test body offers one parameterless tool`() {
        val body = Json.parseToJsonElement(RoleToolTest.testBody(ProviderSpec.API_CHAT, "model-x")).jsonObject
        val tools = body.getValue("tools").jsonArray
        assertEquals(1, tools.size)
        val fn = tools.single().jsonObject.getValue("function").jsonObject
        assertEquals("clavent_ping", fn.getValue("name").jsonPrimitive.content)
        assertTrue(fn.getValue("parameters").jsonObject.getValue("properties").jsonObject.isEmpty())
        assertEquals("model-x", body.getValue("model").jsonPrimitive.content)
    }

    @Test fun `anthropic tool test body offers one parameterless tool`() {
        val body = Json.parseToJsonElement(RoleToolTest.testBody(ProviderSpec.API_ANTHROPIC, "model-x")).jsonObject
        val tools = body.getValue("tools").jsonArray
        val tool = tools.single().jsonObject
        assertEquals("clavent_ping", tool.getValue("name").jsonPrimitive.content)
        assertTrue(tool.getValue("input_schema").jsonObject.getValue("properties").jsonObject.isEmpty())
    }

    @Test fun `responses tool test body offers one parameterless tool`() {
        val body = Json.parseToJsonElement(RoleToolTest.testBody(ProviderSpec.API_RESPONSES, "model-x")).jsonObject
        val tools = body.getValue("tools").jsonArray
        val tool = tools.single().jsonObject
        assertEquals("function", tool.getValue("type").jsonPrimitive.content)
        assertEquals("clavent_ping", tool.getValue("name").jsonPrimitive.content)
        assertTrue(tool.getValue("parameters").jsonObject.getValue("properties").jsonObject.isEmpty())
    }

    @Test fun `no field stands where Google does not know it`() {
        val body = Json.parseToJsonElement(RoleToolTest.testBody(ProviderSpec.API_CHAT, "gemini-3.8-flash")).jsonObject
        assertEquals(setOf("model", "max_tokens", "messages", "tool_choice", "reasoning_effort", "tools"), body.keys)
        val tool = body.getValue("tools").jsonArray.single().jsonObject
        assertEquals(setOf("type", "function"), tool.keys)
        assertEquals(setOf("name", "description"), tool.getValue("function").jsonObject.keys)
    }

    @Test fun `the token budget leaves thinking models room to call the tool`() {
        listOf(ProviderSpec.API_CHAT, ProviderSpec.API_ANTHROPIC, ProviderSpec.API_RESPONSES).forEach { api ->
            val body = Json.parseToJsonElement(RoleToolTest.testBody(api, "model-x")).jsonObject
            val budget = (body["max_tokens"] ?: body.getValue("max_output_tokens")).jsonPrimitive.content.toInt()
            assertTrue("$api budget $budget", budget >= 1024)
        }
    }

    @Test fun `a chat completions tool call is recognized`() {
        val call =
            """{"choices":[{"message":{"tool_calls":[{"function":{"name":"clavent_ping"}}]}}]}"""
        val plain = """{"choices":[{"message":{"content":"OK"}}]}"""
        assertTrue(RoleToolTest.hasToolCall(ProviderSpec.API_CHAT, call))
        assertFalse(RoleToolTest.hasToolCall(ProviderSpec.API_CHAT, plain))
    }

    @Test fun `a responses function call is recognized`() {
        val text = """{"output":[{"type":"function_call","name":"clavent_ping","arguments":"{}"}]}"""
        assertTrue(RoleToolTest.hasToolCall(ProviderSpec.API_RESPONSES, text))
        assertFalse(RoleToolTest.hasToolCall(ProviderSpec.API_RESPONSES, """{"output":[{"type":"message"}]}"""))
    }

    @Test fun `an anthropic tool use is recognized`() {
        val text = """{"content":[{"type":"tool_use","name":"clavent_ping","input":{}}]}"""
        val plain = """{"content":[{"type":"text","text":"OK"}]}"""
        assertTrue(RoleToolTest.hasToolCall(ProviderSpec.API_ANTHROPIC, text))
        assertFalse(RoleToolTest.hasToolCall(ProviderSpec.API_ANTHROPIC, plain))
    }

    @Test fun `an unparsable answer holds no tool call`() {
        assertFalse(RoleToolTest.hasToolCall(ProviderSpec.API_CHAT, "not json"))
    }

    @Test fun `auth answers are auth`() {
        assertEquals(RoleTestFailure.AUTH, RoleToolTest.classifyFailure(401, "bad key", timedOut = false))
        assertEquals(RoleTestFailure.AUTH, RoleToolTest.classifyFailure(403, null, timedOut = false))
    }

    @Test fun `quota answers are quota`() {
        assertEquals(RoleTestFailure.QUOTA, RoleToolTest.classifyFailure(429, null, timedOut = false))
        assertEquals(RoleTestFailure.QUOTA, RoleToolTest.classifyFailure(400, "insufficient quota", timedOut = false))
        assertEquals(RoleTestFailure.QUOTA, RoleToolTest.classifyFailure(402, "balance too low", timedOut = false))
    }

    @Test fun `a provider that rejects tools has no tool support`() {
        assertEquals(
            RoleTestFailure.NO_TOOL_SUPPORT,
            RoleToolTest.classifyFailure(400, "tools are not supported by this model", timedOut = false),
        )
        assertEquals(
            RoleTestFailure.NO_TOOL_SUPPORT,
            RoleToolTest.classifyFailure(400, "function calling is unsupported", timedOut = false),
        )
    }

    @Test fun `a timeout is a timeout and no answer at all is the network`() {
        assertEquals(RoleTestFailure.TIMEOUT, RoleToolTest.classifyFailure(null, null, timedOut = true))
        assertEquals(RoleTestFailure.NETWORK, RoleToolTest.classifyFailure(null, null, timedOut = false))
    }

    @Test fun `other http answers stay http`() {
        assertEquals(RoleTestFailure.HTTP, RoleToolTest.classifyFailure(500, "boom", timedOut = false))
        assertEquals(RoleTestFailure.HTTP, RoleToolTest.classifyFailure(400, "bad request", timedOut = false))
    }
}
