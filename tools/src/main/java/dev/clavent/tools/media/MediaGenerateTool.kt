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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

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
    fun defaultModel(kind: String): String? =
        (if (kind == MediaProviderHealth.KIND_VIDEO) videoModels else imageModels).firstOrNull() ?: models.firstOrNull()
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
    private val failures = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val cooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val stickyByKind = java.util.concurrent.ConcurrentHashMap<String, String>()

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

/** A provider's answer with its headers (names in lower case). */
class MediaReply(
    val code: Int,
    val text: String,
    val headers: Map<String, String> = emptyMap(),
)

/** Blocking HTTP for generation calls; the fake in tests records and replies without a network. */
interface MediaHttp {
    fun postJson(
        url: String,
        bearer: String,
        json: String,
    ): Pair<Int, String>

    fun getJson(
        url: String,
        bearer: String,
    ): Pair<Int, String> = throw UnsupportedOperationException("GET not supported")

    fun getBytes(url: String): ByteArray

    fun getBytes(
        url: String,
        bearer: String?,
    ): ByteArray = getBytes(url)

    /** One request with exactly these headers; a redirect is an answer, never followed (the key would go along). */
    fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        json: String?,
    ): MediaReply = throw UnsupportedOperationException("send not supported")

    fun getBytes(
        url: String,
        headers: Map<String, String>,
    ): ByteArray = getBytes(url)
}

class UrlConnectionMediaHttp : MediaHttp {
    override fun postJson(
        url: String,
        bearer: String,
        json: String,
    ): Pair<Int, String> = requestText("POST", url, bearer, json)

    override fun getJson(
        url: String,
        bearer: String,
    ): Pair<Int, String> = requestText("GET", url, bearer, null)

    private fun requestText(
        method: String,
        url: String,
        bearer: String,
        body: String?,
    ): Pair<Int, String> = request(method, url, mapOf("Authorization" to "Bearer $bearer"), body, follow = true).let { it.code to it.text }

    override fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        json: String?,
    ): MediaReply = request(method, url, headers, json, follow = false)

    private fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        follow: Boolean,
    ): MediaReply {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = follow
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 180_000
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.setRequestProperty("Content-Type", "application/json")
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        return try {
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val answered =
                connection.headerFields.orEmpty().entries
                    .mapNotNull { (name, values) -> name?.lowercase()?.let { it to values.lastOrNull().orEmpty() } }
                    .toMap()
            MediaReply(connection.responseCode, text, answered)
        } finally {
            connection.disconnect()
        }
    }

    override fun getBytes(url: String): ByteArray = getBytes(url, emptyMap())

    override fun getBytes(
        url: String,
        bearer: String?,
    ): ByteArray = getBytes(url, bearer?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty())

    override fun getBytes(
        url: String,
        headers: Map<String, String>,
    ): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 120_000
        // A file is often handed over to a storage site: that one is asked without the headers, so the key stays home.
        connection.instanceFollowRedirects = headers.isEmpty()
        headers.forEach(connection::setRequestProperty)
        try {
            val next = connection.getHeaderField("Location").takeIf { headers.isNotEmpty() && connection.responseCode in 300..399 }
            if (next != null) {
                val address = URL(URL(url), next)
                check(address.protocol == "https") { "the file moved to an address without https, which I do not open" }
                return getBytes(address.toString())
            }
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("download failed: HTTP ${connection.responseCode}")
            }
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_IMAGE_BYTES) throw IllegalStateException("downloaded file exceeds 20 MB")
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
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
// Public since the :tools extraction (G2/A1): MediaProviderHealthTest in :app exercises ordering.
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
                "FAILED: no API key for ${ordered.first().displayName}; add it in Settings > Model services.",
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_IMAGE, provider.id)
                lastError = "${provider.id}: ${e.message}" + learnHint(provider, MediaProviderHealth.KIND_IMAGE, providerModel, ends)
            }
        }

        if (bytes == null || selected == null || model == null) {
            if (ordered.none { !it.key.isNullOrBlank() }) {
                return ToolResult(
                    "FAILED: no API key for ${ordered.first().displayName}; add it in Settings > Model services.",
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

    private fun kotlinx.serialization.json.JsonObjectBuilder.putJsonArrayAddUserMessage(prompt: String) {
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
                    runCatching { java.util.Base64.getMimeDecoder().decode(parsed.data) }.getOrNull()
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

/** The two async video APIs in use: OpenRouter's videos endpoint and the Sora-style one. */
enum class VideoApiStyle { OPENROUTER, SORA, END }

/** Field extraction from the providers' submit/status JSON (shapes differ per provider). */
internal object MediaVideoResponse {
    fun jobId(body: String): String? {
        val root = jsonObject(body) ?: return null
        return findString(root, listOf("id", "request_id", "job_id", "prediction_id"))
    }

    fun status(body: String): String? {
        val root = jsonObject(body) ?: return null
        return findString(root, listOf("status", "state"))?.lowercase()
    }

    fun videoUrl(body: String): String? {
        val root = jsonObject(body) ?: return null
        findString(root, listOf("video_url", "output_url", "content_url", "url"))?.let { return it }
        for (nestedKey in listOf("data", "result", "output")) {
            val nested = root[nestedKey] as? JsonObject ?: continue
            findString(nested, listOf("video_url", "output_url", "content_url", "url"))?.let { return it }
        }
        val output = root["output"]
        if (output is JsonPrimitive) return output.contentOrNull
        (output as? JsonArray)?.firstOrNull()?.let { first ->
            (first as? JsonPrimitive)?.contentOrNull?.let { return it }
            ((first as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull?.let { return it }
        }
        return null
    }

    fun errorText(body: String): String? {
        val root = jsonObject(body) ?: return null
        (root["error"] as? JsonObject)?.str("message")?.let { return it }
        (root["error"] as? JsonPrimitive)?.contentOrNull?.let { return it }
        return root.str("detail") ?: root.str("message")
    }

    private fun jsonObject(body: String): JsonObject? {
        val parsed = runCatching { Json.parseToJsonElement(body) as? JsonObject }
        return parsed.getOrNull()
    }

    private fun findString(
        obj: JsonObject,
        keys: List<String>,
    ): String? {
        for (key in keys) {
            obj.str(key)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        val data = obj["data"] as? JsonObject ?: return null
        for (key in keys) {
            data.str(key)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** In-process registry of submitted video jobs (lost on process death; the provider job is then orphaned). */
class MediaVideoJobs {
    class Job(
        val id: String,
        val provider: MediaProvider,
        val style: VideoApiStyle,
        val providerJobId: String,
        val model: String,
        /** Where to ask when the style is [VideoApiStyle.END]. */
        val end: MediaEnd? = null,
        /** A video the provider sent back at once. */
        val ready: ByteArray? = null,
    ) {
        var lastStatus: String = "running"
        var output: File? = null
        var error: String? = null
    }

    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    fun put(
        provider: MediaProvider,
        style: VideoApiStyle,
        providerJobId: String,
        model: String,
        end: MediaEnd? = null,
        ready: ByteArray? = null,
    ): Job {
        val job = Job("vjob-" + UUID.randomUUID().toString().take(8), provider, style, providerJobId, model, end, ready)
        jobs[job.id] = job
        return job
    }

    fun find(id: String): Job? = jobs[id]
}

/**
 * Remote AI video generation, submit half (ADR-0056 P5): starts the provider
 * job and returns its local id immediately; [MediaVideoStatusTool] polls and
 * downloads. SENSITIVE: every submit asks first, and the approval card shows
 * prompt, provider and model.
 */
class MediaGenerateVideoTool(
    private val rulesLazy: Lazy<FileRules>,
    private val providers: () -> List<MediaProvider>,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp,
    private val jobs: MediaVideoJobs,
    private val health: MediaProviderHealth = MediaProviderHealth(),
    private val gate: MediaImageGate = MediaImageGate.NONE,
    private val ends: MediaEndStore = MediaEndStore.None,
) : SimpleTool(
        "media_generate_video",
        "files",
        Risk.SENSITIVE,
        "Start a remote AI video generation job with a configured model provider (Settings > Model services) and " +
            "return its job id immediately. prompt: what the video should show; optional provider id, model and " +
            "seconds (requested length). Then call media_video_status with the returned job_id to poll progress " +
            "and download the finished MP4 into shared storage. When it says that a provider's address for videos is not " +
            "known, learn it with media_end_save and try again.\nPolicy: always asks.",
        {
            string("prompt", "What the video should show", required = true)
            string("provider", "Provider id from Settings > Model services (default: preferred provider with a key)")
            string("model", "Video model id (default: the user's video pick in Settings, else the provider's first model that makes videos)")
            integer("seconds", "Requested video length in seconds (provider-dependent)")
        },
    ) {
    private val rules get() = rulesLazy.value

    override fun summarize(args: JsonObject): String {
        val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val available = runCatching { providers() }.getOrDefault(emptyList())
        val choice =
            resolveMediaImageChoice(
                (args["provider"] as? JsonPrimitive)?.contentOrNull,
                (args["model"] as? JsonPrimitive)?.contentOrNull,
                gate.videoPick(),
                available,
            )
        val providerId = choice.providerId
        val modelArg = choice.model
        val resolved =
            runCatching {
                if (available.isEmpty()) {
                    null
                } else {
                    orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_VIDEO, health).firstOrNull()
                }
            }.getOrNull()
        val providerName = resolved?.displayName ?: providerId ?: "default provider"
        val model = modelArg?.takeIf { it.isNotBlank() } ?: resolved?.defaultModel(MediaProviderHealth.KIND_VIDEO) ?: "default model"
        return "media_generate_video: $model via $providerName — ${prompt.take(160)}"
    }

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val prompt = args.reqStr("prompt").trim()
        if (prompt.length > MAX_PROMPT_CHARS) {
            throw ToolArgumentException("prompt is longer than $MAX_PROMPT_CHARS characters")
        }
        val seconds =
            args.int("seconds")?.also {
                if (it !in 1..30) throw ToolArgumentException("seconds must be within 1..30")
            }
        val available = providers()
        if (available.isEmpty()) {
            return ToolResult(
                "FAILED: no model provider is configured; add one in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        val choice =
            resolveMediaImageChoice(args.str("provider"), args.str("model")?.takeIf { it.isNotBlank() }, gate.videoPick(), available)
        val providerId = choice.providerId
        val ordered =
            orderedMediaProviders(available, providerId, MediaProviderHealth.KIND_VIDEO, health)
        if (providerId != null && ordered.first().key.isNullOrBlank()) {
            return ToolResult(
                "FAILED: no API key for ${ordered.first().displayName}; add it in Settings > Model services.",
                Effect.NEEDS_USER,
            )
        }
        var job: MediaVideoJobs.Job? = null
        var lastError: String? = null
        for (provider in ordered) {
            val providerKey = provider.key?.takeIf { it.isNotBlank() } ?: continue
            val providerModel = choice.model ?: provider.defaultModel(MediaProviderHealth.KIND_VIDEO) ?: continue
            try {
                val submitted =
                    withContext(Dispatchers.IO) { submit(provider, providerKey, providerModel, prompt, seconds) }
                health.recordSuccess(MediaProviderHealth.KIND_VIDEO, provider.id)
                job = jobs.put(provider, submitted.style, submitted.providerJobId, providerModel, submitted.end, submitted.ready)
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                health.recordFailure(MediaProviderHealth.KIND_VIDEO, provider.id)
                lastError = "${provider.id}: ${e.message}" + learnHint(provider, MediaProviderHealth.KIND_VIDEO, providerModel, ends)
            }
        }
        val started =
            job
                ?: return if (ordered.none { !it.key.isNullOrBlank() }) {
                    ToolResult(
                        "FAILED: no API key for ${ordered.first().displayName}; add it in Settings > Model services.",
                        Effect.NEEDS_USER,
                    )
                } else {
                    ToolResult(
                        "FAILED: all providers failed (${lastError ?: "no provider with a key and a model"})",
                        Effect.FAILED,
                    )
                }
        return ToolResult(
            "Started video job ${started.id} on ${started.provider.displayName} with ${started.model} " +
                "(provider job ${started.providerJobId}). " +
                "Call media_video_status with job_id ${started.id} to check progress and download the result.",
            Effect.CHANGED,
        )
    }

    private class Submitted(
        val style: VideoApiStyle,
        val providerJobId: String,
        val end: MediaEnd? = null,
        val ready: ByteArray? = null,
    )

    private fun submit(
        provider: MediaProvider,
        key: String,
        model: String,
        prompt: String,
        seconds: Int?,
    ): Submitted {
        knownEnd(ends, provider, MediaProviderHealth.KIND_VIDEO, model)?.let { end ->
            return when (val reply = MediaEndRun(http).start(end, key, model, prompt, seconds)) {
                is MediaEndReply.Ready -> Submitted(VideoApiStyle.END, "done", end, reply.bytes)
                is MediaEndReply.Working -> Submitted(VideoApiStyle.END, reply.jobId, end)
            }
        }
        val base = provider.baseUrl.trimEnd('/')
        val preferred =
            if (base.contains("openrouter", ignoreCase = true)) VideoApiStyle.OPENROUTER else VideoApiStyle.SORA
        val styles = listOf(VideoApiStyle.OPENROUTER, VideoApiStyle.SORA).sortedBy { it != preferred }
        var lastError: Exception? = null
        for (style in styles) {
            try {
                val (url, body) =
                    when (style) {
                        VideoApiStyle.OPENROUTER ->
                            "$base/videos/generations" to
                                buildJsonObject {
                                    put("model", model)
                                    put("prompt", prompt)
                                    if (seconds != null) put("duration", seconds)
                                }.toString()
                        else ->
                            "$base/videos" to
                                buildJsonObject {
                                    put("model", model)
                                    put("prompt", prompt)
                                    if (seconds != null) put("seconds", seconds.toString())
                                    put("size", "1280x720")
                                }.toString()
                    }
                val (code, text) = http.postJson(url, key, body)
                if (code !in 200..299) {
                    throw IllegalStateException("video request failed: HTTP $code: ${text.take(300)}")
                }
                val providerJobId =
                    MediaVideoResponse.jobId(text)
                        ?: throw IllegalStateException("provider response contained no job id: ${text.take(200)}")
                return Submitted(style, providerJobId)
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("video submission failed")
    }

    private companion object {
        const val MAX_PROMPT_CHARS = 2000
    }
}

/**
 * Polls a job from [MediaGenerateVideoTool]; on completion downloads the MP4
 * into Download/Clavent (the already-approved side effect of the submit call,
 * so this tool itself stays READ).
 */
class MediaVideoStatusTool(
    private val rulesLazy: Lazy<FileRules>,
    private val jobs: MediaVideoJobs,
    private val hasStoragePermission: () -> Boolean,
    private val http: MediaHttp,
    private val pollIntervalMs: Long = 3_000,
    private val pollBudgetMs: Long = 20_000,
    private val ends: MediaEndStore = MediaEndStore.None,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : SimpleTool(
        "media_video_status",
        "files",
        Risk.READ,
        "Check a media_generate_video job: poll its provider; when the video is ready, download it into shared " +
            "storage and report the path; when it is still generating, report its status so the caller can ask " +
            "again later.\nPolicy: read runs directly.",
        {
            string("job_id", "The job id returned by media_generate_video", required = true)
        },
    ) {
    private val rules get() = rulesLazy.value

    override suspend fun run(args: Args): ToolResult {
        if (!hasStoragePermission()) return storageNeeded()
        val jobId = args.reqStr("job_id")
        val job =
            jobs.find(jobId)
                ?: return ToolResult(
                    "FAILED: unknown job_id $jobId (jobs live in this app process; submit again after a restart).",
                    Effect.FAILED,
                )
        job.output?.let { file ->
            if (file.isFile) {
                return ToolResult(
                    "Video ready: ${shownPath(rules, file)} (${file.length()} bytes, mp4) — job $jobId.",
                    Effect.CHANGED,
                    verification = Verification.VERIFIED,
                )
            }
        }
        job.error?.let { error ->
            return ToolResult("FAILED: video job $jobId failed: $error", Effect.FAILED)
        }
        val bytes =
            try {
                withContext(Dispatchers.IO) { pollAndDownload(job) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return ToolResult("FAILED: ${e.javaClass.simpleName}: ${e.message}", Effect.FAILED)
            }
        job.error?.let { error ->
            return ToolResult("FAILED: video job $jobId failed: $error", Effect.FAILED)
        }
        if (bytes == null) {
            return ToolResult("Video job $jobId is still ${job.lastStatus} on ${job.provider.displayName}.", Effect.NO_CHANGE)
        }
        val output = File(rules.root, "${AgentFolder.PATH}/video-${jobId.removePrefix("vjob-")}.mp4")
        withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
        }
        job.output = output
        return ToolResult(
            "Wrote ${shownPath(rules, output)} (${bytes.size} bytes, mp4, ${job.model} via ${job.provider.displayName}).",
            Effect.CHANGED,
            verification = Verification.VERIFIED,
        )
    }

    /** Polls until the provider finishes or the budget runs out; null while still generating. */
    private fun pollAndDownload(job: MediaVideoJobs.Job): ByteArray? {
        val base = job.provider.baseUrl.trimEnd('/')
        val key = job.provider.key.orEmpty()
        job.end?.let { return job.ready ?: askEnd(job, it, key) }
        val statusUrl =
            when (job.style) {
                VideoApiStyle.OPENROUTER -> "$base/videos/generations/${job.providerJobId}"
                else -> "$base/videos/${job.providerJobId}"
            }
        val deadline = System.currentTimeMillis() + pollBudgetMs
        while (true) {
            val (code, body) = http.getJson(statusUrl, key)
            if (code !in 200..299) {
                throw IllegalStateException("video status request failed: HTTP $code: ${body.take(300)}")
            }
            val status = MediaVideoResponse.status(body) ?: "running"
            job.lastStatus = status
            when (status) {
                in COMPLETED_STATUSES -> {
                    val url = MediaVideoResponse.videoUrl(body)
                    return when {
                        url != null -> http.getBytes(url, null)
                        job.style == VideoApiStyle.SORA -> http.getBytes("$base/videos/${job.providerJobId}/content", key)
                        else -> throw IllegalStateException("video completed but the response contained no download URL")
                    }
                }
                in FAILED_STATUSES -> {
                    job.error = MediaVideoResponse.errorText(body) ?: "provider reported failure (status $status)"
                    return null
                }
                else -> {
                    if (System.currentTimeMillis() >= deadline) return null
                    Thread.sleep(pollIntervalMs.coerceAtLeast(1))
                }
            }
        }
    }

    private fun askEnd(
        job: MediaVideoJobs.Job,
        end: MediaEnd,
        key: String,
    ): ByteArray? {
        val deadline = System.currentTimeMillis() + pollBudgetMs
        while (true) {
            val reply =
                try {
                    MediaEndRun(http).ask(end, key, job.providerJobId)
                } catch (e: MediaEndFailed) {
                    job.error = e.message
                    return null
                }
            when (reply) {
                is MediaEndReply.Ready -> {
                    // A saved address has now shown that it works; one the app ships needs no note.
                    if (end in ends.all()) ends.save(end.copy(provenAt = nowMs()))
                    return reply.bytes
                }
                is MediaEndReply.Working -> job.lastStatus = reply.state
            }
            if (System.currentTimeMillis() >= deadline) return null
            Thread.sleep(pollIntervalMs.coerceAtLeast(1))
        }
    }

    private companion object {
        val COMPLETED_STATUSES = setOf("completed", "succeeded", "success", "done", "finished")
        val FAILED_STATUSES = setOf("failed", "error", "cancelled", "canceled")
    }
}
