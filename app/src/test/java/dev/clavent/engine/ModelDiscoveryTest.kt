package dev.clavent.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDiscoveryTest {
    private val discovery = ModelDiscovery()

    @Test
    fun `model and test urls use each api endpoint`() {
        val baseUrl = "https://api.example.com/v1"
        val endpoints =
            mapOf(
                ProviderSpec.API_CHAT to "chat/completions",
                ProviderSpec.API_RESPONSES to "responses",
                ProviderSpec.API_ANTHROPIC to "messages",
            )

        assertEquals("$baseUrl/models", ModelDiscovery.modelsUrl(baseUrl))
        endpoints.forEach { (api, path) ->
            assertEquals("$baseUrl/$path", ModelDiscovery.testUrl(baseUrl, api))
        }
        assertNull(ModelDiscovery.testUrl(baseUrl, "unsupported-api"))
    }

    @Test
    fun `urls trim whitespace and trailing slashes without duplicating endpoints`() {
        val baseUrl = "  https://api.example.com/v1///  "
        val normalized = "https://api.example.com/v1"

        assertEquals("$normalized/models", ModelDiscovery.modelsUrl(baseUrl))
        assertEquals("$normalized/chat/completions", ModelDiscovery.testUrl(baseUrl, ProviderSpec.API_CHAT))
        assertEquals("$normalized/responses", ModelDiscovery.testUrl(baseUrl, ProviderSpec.API_RESPONSES))
        assertEquals("$normalized/messages", ModelDiscovery.testUrl(baseUrl, ProviderSpec.API_ANTHROPIC))

        assertEquals("$normalized/models", ModelDiscovery.modelsUrl("$normalized/models///"))
        assertEquals("$normalized/responses", ModelDiscovery.testUrl("$normalized/responses/", ProviderSpec.API_RESPONSES))
    }

    @Test
    fun `url helpers reject unsafe schemes missing hosts and userinfo`() {
        val invalidBaseUrls =
            listOf(
                "file:///etc/passwd",
                "ftp://api.example.com/v1",
                "mailto:models@example.com",
                "api.example.com/v1",
                "http:///v1",
                "https://user:password@api.example.com/v1",
            )

        invalidBaseUrls.forEach { baseUrl ->
            assertNull("modelsUrl accepted $baseUrl", ModelDiscovery.modelsUrl(baseUrl))
            assertNull("testUrl accepted $baseUrl", ModelDiscovery.testUrl(baseUrl, ProviderSpec.API_CHAT))
        }
    }

    @Test
    fun `chat test body carries the escaped model and chat completion fields`() {
        val model = "model-\"quoted\"\\path\n☃"
        val body = ModelDiscovery.testBody(ProviderSpec.API_CHAT, model).parseJsonObject()

        assertEquals(setOf("model", "max_tokens", "messages"), body.keys)
        assertEquals(model, body.getValue("model").jsonPrimitive.content)
        assertEquals(8, body.getValue("max_tokens").jsonPrimitive.int)
        assertUserMessage(body)
    }

    @Test
    fun `anthropic test body carries the escaped model and messages fields`() {
        val model = "claude-\"quoted\"\\path\n☃"
        val body = ModelDiscovery.testBody(ProviderSpec.API_ANTHROPIC, model).parseJsonObject()

        assertEquals(setOf("model", "max_tokens", "messages"), body.keys)
        assertEquals(model, body.getValue("model").jsonPrimitive.content)
        assertEquals(8, body.getValue("max_tokens").jsonPrimitive.int)
        assertUserMessage(body)
    }

    @Test
    fun `responses test body carries the escaped model and responses fields`() {
        val model = "gpt-\"quoted\"\\path\n☃"
        val body = ModelDiscovery.testBody(ProviderSpec.API_RESPONSES, model).parseJsonObject()

        assertEquals(setOf("model", "max_output_tokens", "input"), body.keys)
        assertEquals(model, body.getValue("model").jsonPrimitive.content)
        assertEquals(16, body.getValue("max_output_tokens").jsonPrimitive.int)
        assertEquals("Reply with OK.", body.getValue("input").jsonPrimitive.content)
    }

    @Test
    fun `parse models reads openai ids and filters invalid duplicate entries`() {
        val response =
            """
            {
              "object": "list",
              "data": [
                {"id": "gpt-4.1"},
                {"id": "gpt-4.1"},
                {"id": "gpt-4.1-mini"},
                {"id": "  "},
                {"id": null},
                {"id": {"unexpected": "object"}},
                "not-an-object",
                {"name": "fallback-name"},
                {"id": "control-\u0000character"},
                {"id": "${"x".repeat(201)}"}
              ]
            }
            """.trimIndent()

        assertEquals(listOf("gpt-4.1", "gpt-4.1-mini", "fallback-name"), discovery.parseModels(response))
    }

    @Test
    fun `parse models reads anthropic names and caps the result`() {
        val namedModels =
            """
            {"models":[{"name":"claude-sonnet"},{"id":"claude-opus"},{"name":""}]}
            """.trimIndent()
        assertEquals(listOf("claude-sonnet", "claude-opus"), discovery.parseModels(namedModels))

        val manyModels =
            (0 until 510).joinToString(prefix = "{\"data\":[", postfix = "]}") { index ->
                """{"id":"model-$index"}"""
            }
        val parsed = discovery.parseModels(manyModels)
        assertEquals(500, parsed.size)
        assertEquals("model-0", parsed.first())
        assertEquals("model-499", parsed.last())
    }

    private fun String.parseJsonObject() = Json.parseToJsonElement(this).jsonObject

    private fun assertUserMessage(body: JsonObject) {
        val messages = body.getValue("messages").jsonArray
        assertEquals(1, messages.size)
        val message = messages.single().jsonObject
        assertEquals("user", message.getValue("role").jsonPrimitive.content)
        assertEquals("Reply with OK.", message.getValue("content").jsonPrimitive.content)
        assertFalse(body.containsKey("max_output_tokens"))
        assertFalse(body.containsKey("input"))
        assertTrue(body["model"]!!.jsonPrimitive.isString)
    }
}
