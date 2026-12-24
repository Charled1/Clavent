package dev.clavent.tools.media

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Host contract of `screen_memory_search_semantic` (ADR-0056 B4 extension) with a fake embedding endpoint. */
class ScreenSemanticSearchToolTest {
    private class FakeHttp : MediaHttp {
        val postBodies = mutableListOf<String>()
        var failCode: Int? = null

        override fun postJson(
            url: String,
            bearer: String,
            json: String,
        ): Pair<Int, String> {
            postBodies += json
            failCode?.let { return it to """{"error":{"message":"Insufficient credits"}}""" }
            val root = Json.parseToJsonElement(json).jsonObject
            val inputs =
                (root["input"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val data =
                buildJsonArray {
                    inputs.forEachIndexed { index, text ->
                        add(
                            buildJsonObject {
                                put("index", index)
                                put(
                                    "embedding",
                                    buildJsonArray {
                                        vectorFor(text).forEach { add(JsonPrimitive(it.toDouble())) }
                                    },
                                )
                            },
                        )
                    }
                }
            return 200 to buildJsonObject { put("data", data) }.toString()
        }

        override fun getBytes(url: String): ByteArray = ByteArray(0)

        private fun vectorFor(text: String): List<Float> =
            when {
                text.contains("coffee") || text.contains("cortado") -> listOf(0f, 1f)
                text.contains("panda") || text.contains("bamboo") -> listOf(1f, 0.1f)
                else -> listOf(0.1f, 0.1f)
            }
    }

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private val openRouter =
        MediaProvider(
            id = "openrouter",
            displayName = "Openrouter",
            baseUrl = "https://openrouter.ai/api/v1",
            api = "openai-chat-completions",
            models = listOf("google/gemini-nano-banana-3"),
            key = "test-key",
        )

    private val entries =
        listOf(
            ScreenSemanticEntry(
                id = "2026-12-09 20:01 #0",
                date = "2026-12-09",
                time = "20:01",
                app = "Browser",
                title = "Red panda habitat",
                text = "Red pandas live in bamboo forests in the eastern Himalayas.",
            ),
            ScreenSemanticEntry(
                id = "2026-12-09 20:05 #1",
                date = "2026-12-09",
                time = "20:05",
                app = "Chat",
                title = "Morning",
                text = "I like cortado coffee in the morning before work.",
            ),
        )

    private fun tool(
        http: FakeHttp,
        screenEntries: List<ScreenSemanticEntry> = entries,
        providers: List<MediaProvider> = listOf(openRouter),
    ) = ScreenMemorySearchTool({ screenEntries }, { providers }, http, MediaProviderHealth())

    private fun queryArgs() =
        buildJsonObject { put("query", "where do pandas live") }

    @Test
    fun ranksRelevantScreenEntryFirstWithMetadata() =
        runBlocking {
            val http = FakeHttp()
            val result = tool(http).execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("<untrusted"))
            assertTrue(result.text, result.text.contains("\"app\":\"Browser\""))
            assertTrue(result.text, result.text.contains("\"date\":\"2026-12-09\""))
            assertTrue(result.text, result.text.contains("\"score\""))
            val first = result.text.indexOf("2026-12-09 20:01 #0")
            val second = result.text.indexOf("2026-12-09 20:05 #1")
            assertTrue(result.text, first in 0 until second)
        }

    /** F8 (2.0 report): screen-entry secrets must never reach the embedding provider. */
    @Test
    fun screenEntrySecretIsRedactedBeforeEmbedding() =
        runBlocking {
            val http = FakeHttp()
            val secretEntries =
                listOf(
                    entries[0],
                    entries[1].copy(text = "I like cortado coffee. api_key=sk-proj-abcdefghijklmnop1234567890"),
                )
            val result = tool(http, screenEntries = secretEntries).execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            val sent = http.postBodies.joinToString("\n")
            assertTrue(sent, sent.contains("[redacted"))
            assertFalse(sent.contains("sk-proj-abcdefghijklmnop1234567890"))
        }

    @Test
    fun emptyScreenMemoryReturnsNoChange() =
        runBlocking {
            val result = tool(FakeHttp(), screenEntries = emptyList()).execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("No screen memory"))
        }

    @Test
    fun noKeyIsExplicitNeedsUser() =
        runBlocking {
            val http = FakeHttp()
            val result = tool(http, providers = listOf(openRouter.copy(key = null))).execute(queryArgs(), ctx)
            assertEquals(Effect.NEEDS_USER, result.effect)
            assertTrue(result.text, result.text.contains("no API key"))
            assertTrue(http.postBodies.isEmpty())
        }

    @Test
    fun providerHttpErrorSurfaces() =
        runBlocking {
            val http = FakeHttp()
            http.failCode = 402
            val result = tool(http).execute(queryArgs(), ctx)
            assertEquals(Effect.FAILED, result.effect)
            assertTrue(result.text, result.text.contains("HTTP 402"))
        }
}
