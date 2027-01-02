package dev.clavent.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.SecureRandom

enum class ModelCheckFailure { AUTH, HTTP, REDIRECT, NETWORK, INVALID_RESPONSE }

sealed interface ModelCheckResult {
    data class Fetched(
        val models: List<String>,
        val visionByModel: Map<String, Boolean> = emptyMap(),
        val profiles: Map<String, ModelProfile> = emptyMap(),
    ) : ModelCheckResult

    data class Tested(val latencyMs: Long) : ModelCheckResult

    /**
     * [code] is the HTTP status when there was one; [detail] is the provider's own short reason (key removed, one line,
     * at most [ModelDiscovery.MAX_DETAIL] chars), or for a redirect the address it points to.
     */
    data class Failed(
        val kind: ModelCheckFailure,
        val code: Int? = null,
        val detail: String? = null,
    ) : ModelCheckResult
}

/** Provider model discovery and a tiny real completion test. Keys are never logged or returned. */
class ModelDiscovery {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetch(
        spec: ProviderSpec,
        key: String?,
    ): ModelCheckResult =
        withContext(Dispatchers.IO) {
            val url = modelsUrl(spec.baseUrl)
            val first = request(spec, key, url, null)
            val missing = (first as? ModelCheckResult.Failed)?.code == HttpURLConnection.HTTP_NOT_FOUND
            if (missing && spec.api != ProviderSpec.API_ANTHROPIC && url?.endsWith("/v1/models") == true) {
                request(spec, key, url.removeSuffix("/v1/models") + "/models", null)
            } else {
                first
            }
        }

    suspend fun test(
        spec: ProviderSpec,
        model: String,
        key: String?,
    ): ModelCheckResult = withContext(Dispatchers.IO) { request(spec, key, testUrl(spec.baseUrl, spec.api), testBody(spec.api, model)) }

    suspend fun testVision(
        spec: ProviderSpec,
        model: String,
        key: String?,
    ): ModelCheckResult = withContext(Dispatchers.IO) { request(spec, key, testUrl(spec.baseUrl, spec.api), visionBody(spec.api, model)) }

    private fun request(
        spec: ProviderSpec,
        key: String?,
        url: String?,
        body: String?,
    ): ModelCheckResult {
        if (url == null || (spec.requiresKey && key.isNullOrBlank())) return ModelCheckResult.Failed(ModelCheckFailure.AUTH)
        val started = System.currentTimeMillis()
        val connection =
            try {
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = if (body == null) "GET" else "POST"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    instanceFollowRedirects = false
                    if (body != null) {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                    }
                    requestHeaders(spec, key).forEach { (name, value) -> setRequestProperty(name, value) }
                }
            } catch (_: Exception) {
                return ModelCheckResult.Failed(ModelCheckFailure.NETWORK)
            }
        return try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = runCatching { connection.errorStream?.use { readBounded(it, MAX_ERROR_BYTES) } }.getOrNull()
                return failure(code, errorBody, connection.getHeaderField("Location"), key)
            }
            val text = readBounded(connection.inputStream)
            val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (root == null) return ModelCheckResult.Failed(ModelCheckFailure.INVALID_RESPONSE)
            if (body == null) {
                val fetched = listing(root)
                if (fetched.profiles.isEmpty()) ModelCheckResult.Failed(ModelCheckFailure.INVALID_RESPONSE) else fetched
            } else {
                ModelCheckResult.Tested(System.currentTimeMillis() - started)
            }
        } catch (_: Exception) {
            ModelCheckResult.Failed(ModelCheckFailure.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(
        input: InputStream,
        limit: Int = MAX_RESPONSE_BYTES,
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) error("provider response too large")
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun parseModels(text: String): List<String> {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        return listing(root).models
    }

    internal fun listing(root: JsonObject): ModelCheckResult.Fetched {
        val profiles = parseListing(root)
        val models = profiles.filterValues { !it.specialist }.keys.toList()
        val vision = profiles.mapNotNull { (id, p) -> p.advertised[ModelFeature.VISION]?.let { id to it } }.toMap()
        return ModelCheckResult.Fetched(models, vision, profiles)
    }

    private fun parseListing(root: JsonObject): Map<String, ModelProfile> {
        val items = (root["data"] as? JsonArray) ?: (root["models"] as? JsonArray) ?: return emptyMap()
        return items.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            // Gateways list decision / embedding models next to chat ones (OpenCode Go); they cannot answer a chat turn.
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            if (type in EXCLUDED_TYPES) return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: (obj["name"] as? JsonPrimitive)?.contentOrNull
            id?.takeIf { value -> value.isNotBlank() && value.length <= 200 && value.none(Char::isISOControl) }
                ?.let { it to advertisedProfile(obj, type) }
        }.distinctBy { it.first }.take(500).toMap()
    }

    companion object {
        private const val TIMEOUT_MS = 15_000
        private const val MAX_RESPONSE_BYTES = 1_048_576
        private const val MAX_ERROR_BYTES = 16_384
        const val MAX_DETAIL = 200
        private val EXCLUDED_TYPES = setOf("decision", "rerank", "moderation")

        /** Set once at app start (G2/A1 seam): :engine has no app BuildConfig. */
        @Volatile private var versionName: String = "dev"

        fun init(versionName: String) {
            this.versionName = versionName
        }

        /** The header OpenCode's gateway (opencode.ai) refuses requests without; null for every other service. */
        fun sessionHeader(baseUrl: String): String? {
            val host = runCatching { URI(baseUrl.trim()).host }.getOrNull()?.lowercase() ?: return null
            return if (host == "opencode.ai" || host.endsWith(".opencode.ai")) "x-opencode-session" else null
        }

        private val USER_AGENT get() = "clavent/$versionName"

        /**
         * Headers every check sends. OpenCode's gateway gets a session id;
         * a check has no session, so it is a fresh random one each time (nothing linkable is sent).
         */
        fun requestHeaders(
            spec: ProviderSpec,
            key: String?,
        ): Map<String, String> =
            buildMap {
                put("User-Agent", USER_AGENT)
                sessionHeader(spec.baseUrl)?.let { name ->
                    val bytes = ByteArray(16).also(SecureRandom()::nextBytes)
                    put(name, bytes.joinToString("") { "%02x".format(it) })
                }
                if (!key.isNullOrBlank()) {
                    if (spec.api == ProviderSpec.API_ANTHROPIC) {
                        put("x-api-key", key)
                        put("anthropic-version", "2023-06-01")
                    } else {
                        put("Authorization", "Bearer $key")
                    }
                }
            }

        /** A non-2xx answer: its kind, its status code and the provider's own short reason (never the key). */
        fun failure(
            code: Int,
            body: String?,
            location: String?,
            key: String?,
        ): ModelCheckResult.Failed {
            if (code in 300..399) {
                val target = location?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { clean(it, key) }
                return ModelCheckResult.Failed(ModelCheckFailure.REDIRECT, code, target)
            }
            val kind = if (code == 401 || code == 403) ModelCheckFailure.AUTH else ModelCheckFailure.HTTP
            return ModelCheckResult.Failed(kind, code, body?.let(::reason)?.let { clean(it, key) }?.ifBlank { null })
        }

        /** The message field of an OpenAI / Anthropic / gateway error body; plain text and HTML pages give none. */
        private fun reason(body: String): String? {
            // Google wraps its error in a list.
            val root = runCatching { Json.parseToJsonElement(body).let { if (it is JsonArray) it.firstOrNull() else it } as? JsonObject }.getOrNull() ?: return null

            fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val error = root["error"]
            return (error as? JsonObject)?.text("message")
                ?: (error as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: root.text("message")
                ?: root.text("detail")
        }

        private fun clean(
            text: String,
            key: String?,
        ): String {
            var out = if (key.isNullOrBlank()) text else text.replace(key, "•••")
            out = out.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim()
            return if (out.length <= MAX_DETAIL) out else out.take(MAX_DETAIL - 1) + "…"
        }

        fun modelsUrl(baseUrl: String): String? = endpoint(baseUrl, "models")

        /** Any endpoint below a provider base (the capability audio/embeddings paths). */
        fun endpointUrl(
            baseUrl: String,
            path: String,
        ): String? = endpoint(baseUrl, path)

        fun testUrl(
            baseUrl: String,
            api: String,
        ): String? =
            when (api) {
                ProviderSpec.API_CHAT -> endpoint(baseUrl, "chat/completions")
                ProviderSpec.API_RESPONSES -> endpoint(baseUrl, "responses")
                ProviderSpec.API_ANTHROPIC -> endpoint(baseUrl, "messages")
                else -> null
            }

        fun testBody(
            api: String,
            model: String,
        ): String =
            when (api) {
                ProviderSpec.API_ANTHROPIC ->
                    """{"model":${JsonPrimitive(model)},"max_tokens":8,"messages":[{"role":"user","content":"Reply with OK."}]}"""
                ProviderSpec.API_RESPONSES ->
                    """{"model":${JsonPrimitive(model)},"max_output_tokens":16,"input":"Reply with OK."}"""
                else ->
                    """{"model":${JsonPrimitive(model)},"max_tokens":8,"messages":[{"role":"user","content":"Reply with OK."}]}"""
            }

        private fun endpoint(
            baseUrl: String,
            path: String,
        ): String? =
            runCatching {
                val uri = URI(baseUrl.trim())
                if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
                val base = ProviderDraft.cleanUrl(baseUrl)
                if (base.endsWith("/$path")) base else "$base/$path"
            }.getOrNull()
    }
}
