package dev.clavent.tools.media

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.memory.MemoryContentPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** Embedding vectors out of a provider's /embeddings response (OpenAI shape, Gemini values shape tolerated). */
internal object MediaEmbeddingResponse {
    fun vectors(body: String): List<FloatArray>? {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val data = root["data"] as? JsonArray
        if (data != null) {
            val indexed =
                data.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val values = (obj["embedding"] as? JsonArray) ?: return@mapNotNull null
                    ((obj["index"] as? JsonPrimitive)?.intOrNull ?: 0) to values
                }
            if (indexed.isNotEmpty()) {
                return indexed.sortedBy { it.first }.map { toFloatArray(it.second) }
            }
        }
        val embeddings = root["embeddings"] as? JsonArray
        if (embeddings != null) {
            return embeddings.mapNotNull { el ->
                val values = ((el as? JsonObject)?.get("values") as? JsonArray) ?: return@mapNotNull null
                toFloatArray(values)
            }.takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun toFloatArray(array: JsonArray): FloatArray = FloatArray(array.size) { i -> ((array[i] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toFloat() }
}

/** The embedding model a provider is assumed to offer when the caller names none. */
internal fun defaultEmbeddingModel(provider: MediaProvider): String? {
    provider.models.firstOrNull { it.contains("embed", ignoreCase = true) }?.let { return it }
    val base = provider.baseUrl.lowercase()
    return if (base.contains("openrouter") || base.contains("openai")) {
        "openai/text-embedding-3-small"
    } else {
        null
    }
}

/**
 * Shared embedding ranker for the semantic search tools: embeds a query and item
 * texts through one provider, ranks by cosine similarity. Vectors are cached
 * in-process keyed by (model, item id, text hash), so repeat searches cost one
 * query embedding at most; edited items re-embed because their hash changes.
 */
class EmbeddingRanker(
    private val http: MediaHttp,
) {
    data class Scored(
        val id: String,
        val text: String,
        val score: Double,
    )

    private val cache = ConcurrentHashMap<String, FloatArray>()

    fun rank(
        provider: MediaProvider,
        key: String,
        model: String,
        query: String,
        items: List<Pair<String, String>>,
        topK: Int,
    ): List<Scored> {
        // F8 (2.0 report): raw secrets must never reach the embedding provider, so the query and every
        // item text are secret-redacted here, before caching or any /embeddings call.
        val safeQuery = MemoryContentPolicy.redact(query)
        val safeItems = items.map { (id, text) -> id to MemoryContentPolicy.redact(text) }
        val queryVector = embedCached(provider, key, model, cacheKey(model, "query", safeQuery), safeQuery)
        val missing = safeItems.filter { (id, text) -> !cache.containsKey(cacheKey(model, id, text)) }
        if (missing.isNotEmpty()) {
            val vectors = embedAll(provider, key, model, missing.map { it.second })
            missing.forEachIndexed { index, (id, text) -> cache[cacheKey(model, id, text)] = vectors[index] }
        }
        val itemVectors = safeItems.map { (id, text) -> cache.getValue(cacheKey(model, id, text)) }
        return safeItems
            .mapIndexed { index, (id, text) -> Scored(id, text, cosine(queryVector, itemVectors[index])) }
            .sortedByDescending { it.score }
            .take(topK)
    }

    private fun embedCached(
        provider: MediaProvider,
        key: String,
        model: String,
        cacheKey: String,
        text: String,
    ): FloatArray {
        cache[cacheKey]?.let { return it }
        val vector = embedAll(provider, key, model, listOf(text)).first()
        cache[cacheKey] = vector
        return vector
    }

    private fun embedAll(
        provider: MediaProvider,
        key: String,
        model: String,
        texts: List<String>,
    ): List<FloatArray> {
        val base = provider.baseUrl.trimEnd('/')
        val out = mutableListOf<FloatArray>()
        for (chunk in texts.chunked(BATCH_SIZE)) {
            val body =
                buildJsonObject {
                    put("model", model)
                    putJsonArray("input") {
                        chunk.forEach { add(JsonPrimitive(it)) }
                    }
                }.toString()
            val (code, text) = http.postJson("$base/embeddings", key, body)
            if (code !in 200..299) {
                throw IllegalStateException("embedding request failed: HTTP $code: ${text.take(300)}")
            }
            val vectors =
                MediaEmbeddingResponse.vectors(text)
                    ?: throw IllegalStateException("embedding response contained no vectors")
            if (vectors.size != chunk.size) {
                throw IllegalStateException("embedding count mismatch (${vectors.size} for ${chunk.size} inputs)")
            }
            out += vectors
        }
        return out
    }

    private fun cacheKey(
        model: String,
        id: String,
        text: String,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it) }
        return "$model|$id|$hash"
    }

    private fun cosine(
        a: FloatArray,
        b: FloatArray,
    ): Double {
        val n = minOf(a.size, b.size)
        if (n == 0) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until n) {
            dot += (a[i] * b[i]).toDouble()
            normA += (a[i] * a[i]).toDouble()
            normB += (b[i] * b[i]).toDouble()
        }
        val denom = sqrt(normA) * sqrt(normB)
        if (denom == 0.0) return 0.0
        return dot / denom
    }

    private companion object {
        const val BATCH_SIZE = 32
    }
}

/**
 * Semantic search over explicit user memories (ADR-0056 B4): item texts and
 * the query are embedded through a configured provider's /embeddings
 * endpoint, ranked by cosine similarity. Vectors are cached in-process
 * keyed by (model, item id, text hash), so repeat searches cost one query
 * embedding at most; edited memories re-embed because their hash changes.
 *
 * SENSITIVE on purpose: the texts leave the device to the provider the user
 * already configured for chat, so every call asks first.
 */
class SemanticMemorySearchTool(
    private val itemsProvider: () -> List<Pair<String, String>>,
    private val providers: () -> List<MediaProvider>,
    private val http: MediaHttp,
    private val health: MediaProviderHealth = MediaProviderHealth(),
) : SimpleTool(
        "memory_search_semantic",
        "memory",
        Risk.SENSITIVE,
        "Semantic search over the user's saved memories (explicit facts/preferences): embeds the query and each " +
            "memory with a configured embedding provider, returns the closest matches with scores. query: what to " +
            "look for in meaning, not keywords; optional provider id and embedding model; top_k (default 5). " +
            "The memory texts are sent to that provider, which is why this tool always asks.\nPolicy: always asks.",
        {
            string("query", "What to look for, in meaning", required = true)
            string("provider", "Provider id from Settings > Model services (default: preferred provider with a key)")
            string("model", "Embedding model id (default: the provider's embedding model)")
            integer("top_k", "How many matches to return (default 5, max 20)")
        },
    ) {
    private val ranker = EmbeddingRanker(http)

    override fun summarize(args: JsonObject): String {
        val query = (args["query"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val providerId = (args["provider"] as? JsonPrimitive)?.contentOrNull
        val resolved =
            runCatching {
                val available = providers()
                if (available.isEmpty()) {
                    null
                } else {
                    orderedMediaProviders(
                        available,
                        providerId,
                        MediaProviderHealth.KIND_EMBEDDINGS,
                        health,
                    ).firstOrNull()
                }
            }.getOrNull()
        val modelArg = (args["model"] as? JsonPrimitive)?.contentOrNull
        val model =
            modelArg?.takeIf { it.isNotBlank() }
                ?: resolved?.let { defaultEmbeddingModel(it) } ?: "default embedding model"
        val providerName = resolved?.displayName ?: providerId ?: "default provider"
        val count = runCatching { itemsProvider().size }.getOrDefault(0)
        val shownQuery = MemoryContentPolicy.redact(query).take(160)
        return "memory_search_semantic via $providerName ($model, $count memories) — $shownQuery"
    }

    override suspend fun run(args: Args): ToolResult {
        val query = args.reqStr("query").trim()
        if (query.length > MAX_QUERY_CHARS) {
            throw ToolArgumentException("query is longer than $MAX_QUERY_CHARS characters")
        }
        val topK =
            (args.int("top_k") ?: 5).also {
                if (it !in 1..20) throw ToolArgumentException("top_k must be within 1..20")
            }
        val items = itemsProvider()
        if (items.isEmpty()) {
            return ToolResult("No memories to search yet.", Effect.NO_CHANGE)
        }
        val available = providers()
        if (available.isEmpty()) {
            return ToolResult(
                "FAILED: no model provider is configured; add one in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        val providerId = args.str("provider")
        val ordered =
            orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_EMBEDDINGS, health)
        if (providerId != null && ordered.first().key.isNullOrBlank()) {
            return ToolResult(
                "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                Effect.NEEDS_USER,
            )
        }
        val explicitModel = args.str("model")?.takeIf { it.isNotBlank() }
        var selected: MediaProvider? = null
        var model: String? = null
        var ranked: List<EmbeddingRanker.Scored>? = null
        var lastError: String? = null
        for (provider in ordered) {
            val providerKey = provider.key?.takeIf { it.isNotBlank() } ?: continue
            val providerModel = explicitModel ?: defaultEmbeddingModel(provider) ?: continue
            try {
                ranked =
                    withContext(Dispatchers.IO) { ranker.rank(provider, providerKey, providerModel, query, items, topK) }
                health.recordSuccess(MediaProviderHealth.KIND_EMBEDDINGS, provider.id)
                selected = provider
                model = providerModel
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_EMBEDDINGS, provider.id)
                lastError = "${provider.id}: ${e.message}"
            }
        }
        if (ranked == null || selected == null || model == null) {
            if (ordered.none { !it.key.isNullOrBlank() }) {
                return ToolResult(
                    "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                    Effect.NEEDS_USER,
                )
            }
            return ToolResult(
                "FAILED: all providers failed (${lastError ?: "no provider has an embedding model; pass model explicitly"})",
                Effect.FAILED,
            )
        }
        val payload =
            buildJsonObject {
                put("query", MemoryContentPolicy.redact(query).take(200))
                put("provider", selected.displayName)
                put("model", model)
                putJsonArray("results") {
                    for ((id, text, score) in ranked) {
                        add(
                            buildJsonObject {
                                put("id", id)
                                put("text", text)
                                put("score", score)
                            },
                        )
                    }
                }
            }
        return ToolResult(untrusted("memory", payload.toString()), Effect.NO_CHANGE)
    }

    private companion object {
        const val MAX_QUERY_CHARS = 2000
    }
}

/** One recent screen-memory entry handed to the semantic screen search (ADR-0056 B4 extension). */
data class ScreenSemanticEntry(
    val id: String,
    val date: String,
    val time: String,
    val app: String,
    val title: String,
    val text: String,
)

/**
 * Semantic search over recent screen-memory entries (what was seen on screen):
 * the same embedding/provider machinery as [SemanticMemorySearchTool], over
 * screen captures instead of explicit memories. SENSITIVE for the same reason:
 * entry texts leave the device to the configured provider, so every call asks.
 * The caller supplies a bounded recent window (see the registration in
 * `mediaTools`); entries are embedded with an in-process cached ranker.
 */
class ScreenMemorySearchTool(
    private val entriesProvider: () -> List<ScreenSemanticEntry>,
    private val providers: () -> List<MediaProvider>,
    private val http: MediaHttp,
    private val health: MediaProviderHealth = MediaProviderHealth(),
) : SimpleTool(
        "screen_memory_search_semantic",
        "memory",
        Risk.SENSITIVE,
        "Semantic search over the user's recent screen memory (what was seen on screen in the last days): embeds " +
            "the query and each recent entry with a configured embedding provider, returns the closest matches " +
            "with scores and app/date metadata. query: what to look for in meaning, not keywords; optional provider " +
            "id and embedding model; top_k (default 5). The entry texts are sent to that provider, which is why " +
            "this tool always asks. For exact-word lookups over all screen memory, memory_search is better.\n" +
            "Policy: always asks.",
        {
            string("query", "What to look for, in meaning", required = true)
            string("provider", "Provider id from Settings > Model services (default: preferred provider with a key)")
            string("model", "Embedding model id (default: the provider's embedding model)")
            integer("top_k", "How many matches to return (default 5, max 20)")
        },
    ) {
    private val ranker = EmbeddingRanker(http)

    override fun summarize(args: JsonObject): String {
        val query = (args["query"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val providerId = (args["provider"] as? JsonPrimitive)?.contentOrNull
        val resolved =
            runCatching {
                val available = providers()
                if (available.isEmpty()) {
                    null
                } else {
                    orderedMediaProviders(
                        available,
                        providerId,
                        MediaProviderHealth.KIND_EMBEDDINGS,
                        health,
                    ).firstOrNull()
                }
            }.getOrNull()
        val modelArg = (args["model"] as? JsonPrimitive)?.contentOrNull
        val model =
            modelArg?.takeIf { it.isNotBlank() }
                ?: resolved?.let { defaultEmbeddingModel(it) } ?: "default embedding model"
        val providerName = resolved?.displayName ?: providerId ?: "default provider"
        val count = runCatching { entriesProvider().size }.getOrDefault(0)
        val shownQuery = MemoryContentPolicy.redact(query).take(160)
        return "screen_memory_search_semantic via $providerName ($model, $count entries) — $shownQuery"
    }

    override suspend fun run(args: Args): ToolResult {
        val query = args.reqStr("query").trim()
        if (query.length > MAX_QUERY_CHARS) {
            throw ToolArgumentException("query is longer than $MAX_QUERY_CHARS characters")
        }
        val topK =
            (args.int("top_k") ?: 5).also {
                if (it !in 1..20) throw ToolArgumentException("top_k must be within 1..20")
            }
        val entries = entriesProvider()
        if (entries.isEmpty()) {
            return ToolResult(
                "No screen memory entries to search yet (screen memory may be off or nothing was captured recently).",
                Effect.NO_CHANGE,
            )
        }
        val available = providers()
        if (available.isEmpty()) {
            return ToolResult(
                "FAILED: no model provider is configured; add one in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        val providerId = args.str("provider")
        val ordered =
            orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_EMBEDDINGS, health)
        if (providerId != null && ordered.first().key.isNullOrBlank()) {
            return ToolResult(
                "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                Effect.NEEDS_USER,
            )
        }
        val explicitModel = args.str("model")?.takeIf { it.isNotBlank() }
        val byId = entries.associateBy { it.id }
        val items = entries.map { it.id to embedText(it) }
        var selected: MediaProvider? = null
        var model: String? = null
        var ranked: List<EmbeddingRanker.Scored>? = null
        var lastError: String? = null
        for (provider in ordered) {
            val providerKey = provider.key?.takeIf { it.isNotBlank() } ?: continue
            val providerModel = explicitModel ?: defaultEmbeddingModel(provider) ?: continue
            try {
                ranked =
                    withContext(Dispatchers.IO) { ranker.rank(provider, providerKey, providerModel, query, items, topK) }
                health.recordSuccess(MediaProviderHealth.KIND_EMBEDDINGS, provider.id)
                selected = provider
                model = providerModel
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_EMBEDDINGS, provider.id)
                lastError = "${provider.id}: ${e.message}"
            }
        }
        if (ranked == null || selected == null || model == null) {
            if (ordered.none { !it.key.isNullOrBlank() }) {
                return ToolResult(
                    "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                    Effect.NEEDS_USER,
                )
            }
            return ToolResult(
                "FAILED: all providers failed (${lastError ?: "no provider has an embedding model; pass model explicitly"})",
                Effect.FAILED,
            )
        }
        val payload =
            buildJsonObject {
                put("query", MemoryContentPolicy.redact(query).take(200))
                put("provider", selected.displayName)
                put("model", model)
                putJsonArray("results") {
                    for ((id, _, score) in ranked) {
                        val entry = byId[id] ?: continue
                        add(
                            buildJsonObject {
                                put("id", entry.id)
                                put("date", entry.date)
                                put("time", entry.time)
                                put("app", entry.app)
                                put("title", entry.title)
                                put("score", score)
                                put("text", entry.text.take(MAX_RESULT_TEXT_CHARS))
                            },
                        )
                    }
                }
            }
        return ToolResult(untrusted("screen-memory", payload.toString()), Effect.NO_CHANGE)
    }

    private fun embedText(entry: ScreenSemanticEntry): String =
        listOf(entry.app, entry.title, entry.text)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .take(MAX_EMBED_TEXT_CHARS)

    private companion object {
        const val MAX_QUERY_CHARS = 2000
        const val MAX_EMBED_TEXT_CHARS = 2000
        const val MAX_RESULT_TEXT_CHARS = 600
    }
}
