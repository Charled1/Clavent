package dev.clavent.tools.media

import dev.clavent.engine.ProviderSpec
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A chat provider reused as a media-generation backend (key already in SecretStore).
 * [priority] breaks ties in default provider ordering (higher first); 0 keeps the
 * configured order. There is no per-provider pricing data, so cost cannot order yet.
 */
data class MediaProvider(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val api: String,
    val models: List<String>,
    val key: String?,
    val priority: Int = 0,
    /** Of [models], the ones known to make pictures / videos; without a named model the first of these is used. */
    val imageModels: List<String> = emptyList(),
    val videoModels: List<String> = emptyList(),
) {
    /** The model to use when nobody named one. */
    fun defaultModel(kind: String): String? = (if (kind == MediaProviderHealth.KIND_VIDEO) videoModels else imageModels).firstOrNull() ?: models.firstOrNull()
}

/**
 * In-process sticky/cooldown health for media providers (ADR-0056 P5 refinement):
 * the last provider that succeeded for a kind is tried first next time, and a
 * failing provider backs off exponentially (30s doubling to a 5-minute cap) so it
 * is tried last while cooling down. State is lost on process death, like the video
 * job registry. All operations are synchronized; the maps are small (one entry per
 * configured provider and kind).
 */
class MediaProviderHealth(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val failures = ConcurrentHashMap<String, Int>()
    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val stickyByKind = ConcurrentHashMap<String, String>()

    @Synchronized
    fun stickyProviderId(kind: String): String? = stickyByKind[kind]

    @Synchronized
    fun cooldownRemainingMs(
        kind: String,
        providerId: String,
    ): Long = maxOf(0L, (cooldownUntilMs[key(kind, providerId)] ?: 0L) - nowMs())

    @Synchronized
    fun isCoolingDown(
        kind: String,
        providerId: String,
    ): Boolean = cooldownRemainingMs(kind, providerId) > 0

    @Synchronized
    fun recordSuccess(
        kind: String,
        providerId: String,
    ) {
        val key = key(kind, providerId)
        failures.remove(key)
        cooldownUntilMs.remove(key)
        stickyByKind[kind] = providerId
    }

    @Synchronized
    fun recordFailure(
        kind: String,
        providerId: String,
    ) {
        val key = key(kind, providerId)
        val count = (failures[key] ?: 0) + 1
        failures[key] = count
        val shift = (count - 1).coerceIn(0, 10)
        val backoffMs = minOf(MAX_BACKOFF_MS, BASE_BACKOFF_MS shl shift)
        cooldownUntilMs[key] = nowMs() + backoffMs
        if (stickyByKind[kind] == providerId) stickyByKind.remove(kind, providerId)
    }

    private fun key(
        kind: String,
        providerId: String,
    ): String = "$kind:$providerId"

    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_VIDEO = "video"
        const val KIND_EMBEDDINGS = "embeddings"
        const val BASE_BACKOFF_MS = 30_000L
        const val MAX_BACKOFF_MS = 300_000L
    }
}

/**
 * Providers in call order: an explicit choice stands alone (health and priority do
 * not apply). Otherwise keyed providers come first, ordered by: not cooling down,
 * the sticky (last successful) provider for [kind], higher [MediaProvider.priority],
 * then configured order. Keyless providers trail in configured order and are skipped
 * by the callers' loops. A cooling-down provider is still tried when every healthy
 * one failed — ordering, not exclusion.
 */
fun orderedMediaProviders(
    available: List<MediaProvider>,
    providerId: String?,
    kind: String? = null,
    health: MediaProviderHealth? = null,
): List<MediaProvider> {
    if (providerId != null) return listOf(resolveMediaProvider(available, providerId))
    val stickyId = if (kind != null && health != null) health.stickyProviderId(kind) else null

    fun coolingDown(provider: MediaProvider): Boolean {
        if (kind == null || health == null) return false
        return health.isCoolingDown(kind, provider.id)
    }
    val keyed =
        available.withIndex().filter { !it.value.key.isNullOrBlank() }
    val sorted =
        keyed
            .sortedWith(
                compareBy<IndexedValue<MediaProvider>> { if (coolingDown(it.value)) 1 else 0 }
                    .thenBy { if (it.value.id == stickyId) 0 else 1 }
                    .thenByDescending { it.value.priority }
                    .thenBy { it.index },
            ).map { it.value }
    return sorted + available.filter { it.key.isNullOrBlank() }
}

/** Where an image hides in provider JSON: base64 ([B64]) or a download [Url]. */
internal sealed interface ParsedImage {
    data class B64(
        val data: String,
        val mime: String?,
    ) : ParsedImage

    data class Url(
        val url: String,
    ) : ParsedImage
}

internal object MediaImageResponse {
    fun parse(body: String): ParsedImage? {
        val root =
            runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        // OpenAI images shape: {"data":[{"b64_json": "..."}]} or {"url": "..."}
        (root["data"] as? JsonArray)?.firstOrNull().let { first ->
            val obj = first as? JsonObject
            obj?.str("b64_json")?.let { return ParsedImage.B64(it, null) }
            obj?.str("url")?.let { return uriOrUrl(it) }
        }
        // OpenRouter/Gemini chat shape: choices[0].message.images[0].image_url.url,
        // or content parts with image_url.
        val message =
            ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
        (message?.get("images") as? JsonArray)?.firstOrNull().let { first ->
            val url = ((first as? JsonObject)?.get("image_url") as? JsonObject)?.str("url")
            if (url != null) return uriOrUrl(url)
        }
        (message?.get("content") as? JsonArray)?.forEach { part ->
            val obj = part as? JsonObject ?: return@forEach
            if (obj.str("type") != "image_url") return@forEach
            val url = (obj["image_url"] as? JsonObject)?.str("url") ?: return@forEach
            return uriOrUrl(url)
        }
        return null
    }

    private fun uriOrUrl(value: String): ParsedImage {
        if (!value.startsWith("data:")) return ParsedImage.Url(value)
        val comma = value.indexOf(',')
        if (comma < 0) return ParsedImage.Url(value)
        val mime = value.substring(5, comma).substringBefore(';').ifBlank { null }
        return ParsedImage.B64(value.substring(comma + 1), mime)
    }

    fun sniffMime(bytes: ByteArray): String? =
        when {
            bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "image/png"
            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
            bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[3] == 'I'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() -> "image/webp"
            bytes.size >= 6 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "image/gif"
            else -> null
        }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/**
 * Remote AI image generation (ADR-0056 P4): reuses a configured chat provider
 * (Settings › Model services) and its stored key, calls its image API, saves
 * the result under Download/Clavent and returns it inline for the chat card.
 * SENSITIVE: every call asks first, and the approval card shows the prompt,
 * provider and model.
 */
class MediaGenerateImageTool(
    private val rulesLazy: Lazy<FileRules>,
    private val providers: () -> List<MediaProvider>,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp = UrlConnectionMediaHttp(),
    private val health: MediaProviderHealth = MediaProviderHealth(),
    private val imageGate: MediaImageGate = MediaImageGate.NONE,
    private val ends: MediaEndStore = MediaEndStore.None,
) : SimpleTool(
        "media_generate_image",
        "files",
        Risk.SENSITIVE,
        "Generate an image with a configured provider (Settings > Model services) and save it on the phone: " +
            "prompt (what the image should show), optional provider id and model (defaults: the user's image pick " +
            "in Settings when set, else the preferred provider with a key — priority, then last success — and its " +
            "first picture model), output path. The file shows in the chat and opens with a tap. When it says that a " +
            "provider's address for pictures is not known, learn it with media_end_save and try again.\nPolicy: always asks.",
        {
            string("prompt", "What the image should show", required = true)
            string("provider", "Provider id from Settings > Model services (default: preferred provider with a key)")
            string("model", "Image model id (default: the provider's first model that makes pictures)")
            string("output", "Where to write, e.g. /sdcard/Download/Clavent/kedi.png")
        },
    ) {
    private val rules get() = rulesLazy.value

    override fun summarize(args: JsonObject): String {
        val summary = mediaImageSummary(args, providers, imageGate) { resolveProvider(it) }
        return summary
    }

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val prompt = args.reqStr("prompt").trim()
        if (prompt.length > MAX_PROMPT_CHARS) throw ToolArgumentException("prompt too long (max $MAX_PROMPT_CHARS)")
        val available = providers()
        if (available.isEmpty()) {
            return ToolResult(
                "FAILED: no model provider is configured; add one in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        val providerId = args.str("provider")
        val explicitModel = args.str("model")?.takeIf { it.isNotBlank() }
        val choice = resolveMediaImageChoice(providerId, explicitModel, imageGate.pick(), available)
        val ordered = orderedMediaProviders(available, choice.providerId, MediaProviderHealth.KIND_IMAGE, health)
        if (providerId != null && ordered.first().key.isNullOrBlank()) {
            return ToolResult(
                "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                Effect.NEEDS_USER,
            )
        }
        var selected: MediaProvider? = null
        var model: String? = null
        var bytes: ByteArray? = null
        var lastError: String? = null
        var overBudget = false
        for (provider in ordered) {
            val providerKey = provider.key?.takeIf { it.isNotBlank() } ?: continue
            val providerModel = choice.model ?: provider.defaultModel(MediaProviderHealth.KIND_IMAGE) ?: continue
            if (imageGate.overBudget(provider.id)) {
                overBudget = true
                continue
            }
            try {
                bytes = withContext(Dispatchers.IO) { generate(provider, providerKey, providerModel, prompt) }
                health.recordSuccess(MediaProviderHealth.KIND_IMAGE, provider.id)
                selected = provider
                model = providerModel
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_IMAGE, provider.id)
                lastError = "${provider.id}: ${e.message}" + learnHint(provider, MediaProviderHealth.KIND_IMAGE, providerModel, ends)
            }
        }

        if (bytes == null || selected == null || model == null) {
            if (ordered.none { !it.key.isNullOrBlank() }) {
                return ToolResult(
                    "FAILED: no API key for ${ordered.first().displayName}; call key_ask with place model.${ordered.first().id}.",
                    Effect.NEEDS_USER,
                )
            }
            if (overBudget && lastError == null) {
                return ToolResult(
                    "FAILED: ${imageGate.budgetExceededText()}",
                    Effect.NEEDS_USER,
                )
            }
            return ToolResult(
                "FAILED: all providers failed (${lastError ?: "no provider with a key and a model"})",
                Effect.FAILED,
            )
        }
        if (bytes.isEmpty()) {
            return ToolResult("FAILED: the provider returned an empty image", Effect.FAILED)
        }
        val imageBytes = bytes
        val mime = MediaImageResponse.sniffMime(imageBytes) ?: "image/png"
        val explicit = args.str("output")
        val output =
            if (explicit != null) {
                rules.resolve(explicit)
                    ?: return ToolResult(
                        "REFUSED: $explicit is outside shared storage or inside another app's private folder.",
                        Effect.FAILED,
                    )
            } else {
                val ext = mime.substringAfter('/').replace("jpeg", "jpg")
                File(rules.root, "${AgentFolder.PATH}/generated-${UUID.randomUUID().toString().take(8)}.$ext")
            }
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(imageBytes)
        }
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${imageBytes.size} bytes, $mime, $model via ${selected.displayName}).",
            Effect.CHANGED,
            image = inlineImage(imageBytes, mime),
            verification = Verification.VERIFIED,
        )
    }

    private fun resolveProvider(providerId: String?): MediaProvider? {
        val available = runCatching { providers() }.getOrDefault(emptyList())
        if (available.isEmpty()) return null
        return if (providerId != null) {
            available.firstOrNull { it.id == providerId }
        } else {
            orderedMediaProviders(available, null, MediaProviderHealth.KIND_IMAGE, health).firstOrNull()
        }
    }

    /** The address known for this model; without one, the provider's native image shape first, then the other shape once. */
    private fun generate(
        provider: MediaProvider,
        key: String,
        model: String,
        prompt: String,
    ): ByteArray {
        knownEnd(ends, provider, MediaProviderHealth.KIND_IMAGE, model)?.let { end ->
            val made = MediaEndRun(http).make(end, key, model, prompt)
            imageGate.record(provider.id, model, made.tokens)
            return made.bytes
        }
        val base = provider.baseUrl.trimEnd('/')
        val chatFirst =
            base.contains("openrouter", ignoreCase = true) || provider.api == ProviderSpec.API_CHAT
        val imagesAttempt: () -> ByteArray = {
            val body =
                buildJsonObject {
                    put("model", model)
                    put("prompt", prompt)
                    put("n", 1)
                    put("size", "1024x1024")
                    put("response_format", "b64_json")
                }.toString()
            val (code, text) = http.postJson("$base/images/generations", key, body)
            if (code !in 200..299) throw IllegalStateException("image request failed: HTTP $code: ${text.take(300)}")
            mediaImageBytes(text, ::bytesOf) { tokens -> imageGate.record(provider.id, model, tokens) }
        }
        val chatAttempt: () -> ByteArray = {
            val body =
                buildJsonObject {
                    put("model", model)
                    putJsonArrayAddUserMessage(prompt)
                    put(
                        "modalities",
                        buildJsonArray {
                            add(JsonPrimitive("image"))
                            add(JsonPrimitive("text"))
                        },
                    )
                }.toString()
            val (code, text) = http.postJson("$base/chat/completions", key, body)
            if (code !in 200..299) throw IllegalStateException("chat image request failed: HTTP $code: ${text.take(300)}")
            mediaImageBytes(text, ::bytesOf) { tokens -> imageGate.record(provider.id, model, tokens) }
        }
        val attempts = if (chatFirst) listOf(chatAttempt, imagesAttempt) else listOf(imagesAttempt, chatAttempt)
        var lastError: Exception? = null
        for (attempt in attempts) {
            try {
                return attempt()
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("image generation failed")
    }

    private fun JsonObjectBuilder.putJsonArrayAddUserMessage(prompt: String) {
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", prompt)
                    },
                )
            },
        )
    }

    private fun bytesOf(parsed: ParsedImage): ByteArray =
        when (parsed) {
            is ParsedImage.B64 -> {
                val bytes =
                    runCatching { Base64.getMimeDecoder().decode(parsed.data) }.getOrNull()
                        ?: throw IllegalStateException("image data is not valid base64")
                bytes
            }
            is ParsedImage.Url -> http.getBytes(parsed.url)
        }

    private companion object {
        const val MAX_PROMPT_CHARS = 2000
    }
}

/** What the agent saved for this model, else what the app ships. */
internal fun knownEnd(
    ends: MediaEndStore,
    provider: MediaProvider,
    kind: String,
    model: String,
): MediaEnd? = ends.all().firstOrNull { it.serves(provider.id, kind, model) } ?: MediaEndsKnown.find(provider, kind, model)

/** What to do after a failure when the usual addresses were only a guess. */
internal fun learnHint(
    provider: MediaProvider,
    kind: String,
    model: String,
    ends: MediaEndStore,
): String {
    val known = knownEnd(ends, provider, kind, model)
    return if (known == null) {
        ". I do not know where ${provider.displayName} makes a $kind with $model and the two usual addresses did not work. " +
            "Read the provider's own API page for this model (web_search, web_fetch), save what it says with media_end_save, then try again."
    } else {
        ". The address I used is ${known.url}${if (known.source.isBlank()) "" else " (from ${known.source})"}. " +
            "If the provider changed it, save the new one with media_end_save; if this is about the key, credit or quota, tell the user."
    }
}

/** Picks the requested provider, or the first one that has a key. Shared by the media generation tools. */
internal fun resolveMediaProvider(
    available: List<MediaProvider>,
    providerId: String?,
): MediaProvider =
    if (providerId != null) {
        available.firstOrNull { it.id == providerId }
            ?: throw ToolArgumentException(
                "unknown provider: $providerId (available: ${available.joinToString { it.id }})",
            )
    } else {
        available.firstOrNull { !it.key.isNullOrBlank() } ?: available.first()
    }
