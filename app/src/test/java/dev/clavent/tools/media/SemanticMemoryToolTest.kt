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

/** Host contract of `memory_search_semantic` (ADR-0056 B4) with a fake embedding endpoint. */
class SemanticMemoryToolTest {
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
                text.contains("conservation") -> listOf(0.9f, 0.2f)
                text.contains("panda") -> listOf(1f, 0.1f)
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

    private val items =
        listOf(
            "id1" to "red panda habitat in bamboo forests",
            "id2" to "I like cortado coffee in the morning",
            "id3" to "panda conservation projects in Nepal",
        )

    private fun tool(
        http: FakeHttp,
        memories: List<Pair<String, String>> = items,
        providers: List<MediaProvider> = listOf(openRouter),
    ) = SemanticMemorySearchTool({ memories }, { providers }, http)

    private fun queryArgs(query: String = "panda habitat") =
        buildJsonObject {
            put("query", query)
        }

    @Test
    fun ranksRelevantMemoriesFirst() =
        runBlocking {
            val http = FakeHttp()
            val result = tool(http).execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("<untrusted"))
            val first = result.text.indexOf("\"id\":\"id1\"")
            val third = result.text.indexOf("\"id\":\"id3\"")
            val second = result.text.indexOf("\"id\":\"id2\"")
            assertTrue(result.text, first in 0 until third && third < second)
            assertTrue(http.postBodies.joinToString(), http.postBodies.all { it.contains("openai/text-embedding-3-small") })
        }

    @Test
    fun secondSearchUsesCacheWithoutNewPosts() =
        runBlocking {
            val http = FakeHttp()
            val search = tool(http)
            search.execute(queryArgs(), ctx)
            val postsAfterFirst = http.postBodies.size
            assertTrue("expected batched posts, got $postsAfterFirst", postsAfterFirst in 1..2)
            search.execute(queryArgs(), ctx)
            assertEquals(postsAfterFirst, http.postBodies.size)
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

    @Test
    fun emptyMemoryReturnsNoChange() =
        runBlocking {
            val result = tool(FakeHttp(), memories = emptyList()).execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(result.text, result.text.contains("No memories"))
        }

    @Test
    fun coolingDownProviderIsSkippedBehindAHealthyOne() =
        runBlocking {
            val bad =
                MediaProvider(
                    id = "bad",
                    displayName = "BadProv",
                    baseUrl = "https://bad.example/v1",
                    api = "openai-chat-completions",
                    models = listOf("bad-embed-model"),
                    key = "bad-key",
                )
            val health = MediaProviderHealth()
            health.recordFailure(MediaProviderHealth.KIND_EMBEDDINGS, "bad")
            val http = FakeHttp()
            val search =
                SemanticMemorySearchTool({ items }, { listOf(bad, openRouter) }, http, health)
            val result = search.execute(queryArgs(), ctx)
            assertEquals(Effect.NO_CHANGE, result.effect)
            assertTrue(http.postBodies.toString(), http.postBodies.none { it.contains("bad-embed-model") })
            assertTrue(
                http.postBodies.toString(),
                http.postBodies.all { it.contains("openai/text-embedding-3-small") },
            )
        }

    /** F8 (2.0 report): raw secrets must never reach the embedding provider, in items or the query. */
    @Test
    fun secretsInMemoriesAndQueryAreRedactedBeforeEmbedding() =
        runBlocking {
            val http = FakeHttp()
            val secretMemories =
                listOf(
                    "id1" to "red panda habitat in bamboo forests",
                    "id2" to "setup note api_key=sk-proj-abcdefghijklmnop1234567890 for the dashboard",
                    "id3" to "my password: hunter2secret for the old account",
                )
            val result =
                tool(http, memories = secretMemories).execute(
                    queryArgs("panda habitat, token sk-proj-abcdefghijklmnop1234567890"),
                    ctx,
                )
            assertEquals(Effect.NO_CHANGE, result.effect)
            val sent = http.postBodies.joinToString("\n")
            assertTrue(sent, sent.contains("[redacted"))
            assertFalse("raw api key embedded", sent.contains("sk-proj-abcdefghijklmnop1234567890"))
            assertFalse("raw password reached the embedding provider", sent.contains("hunter2secret"))
            assertFalse(result.text.contains("sk-proj-abcdefghijklmnop1234567890"))
        }

    @Test
    fun summarizeShowsQueryProviderAndModel() {
        val summary =
            tool(FakeHttp()).summarize(
                buildJsonObject {
                    put("query", "panda habitat")
                    put("provider", "openrouter")
                },
            )
        assertTrue(summary, summary.contains("panda habitat"))
        assertTrue(summary, summary.contains("Openrouter"))
        assertTrue(summary, summary.contains("openai/text-embedding-3-small"))
    }
}
