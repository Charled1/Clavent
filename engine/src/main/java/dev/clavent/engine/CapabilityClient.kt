package dev.clavent.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** Why a capability call failed, in the words the capability card shows. */
enum class CapabilityFailure { AUTH, QUOTA, TIMEOUT, NETWORK, HTTP, INVALID_RESPONSE, UNSUPPORTED }

/** The outcome of one capability call; [Failed.detail] is the provider's short reason, never the key. */
sealed interface CapabilityResult<out T> {
    data class Ok<out T>(val value: T, val latencyMs: Long) : CapabilityResult<T>

    data class Failed(
        val kind: CapabilityFailure,
        val code: Int? = null,
        val detail: String? = null,
    ) : CapabilityResult<Nothing>
}

/** One capability call's target: the configured service, its model, and its key (headers only, never logged). */
data class CapabilityCall(val spec: ProviderSpec, val model: String, val key: String?)

/**
 * ROADMAP 3b-3: the OpenAI-compatible capability endpoints of an already configured model service —
 * `POST /audio/transcriptions` (multipart upload), `POST /audio/speech` (JSON in, audio bytes out) and
 * `POST /embeddings` (JSON in, vectors out). Plain [HttpURLConnection] like the model checks next to it;
 * keys live only in the request headers and are never logged or returned.
 */
class CapabilityClient {
    suspend fun transcribe(
        call: CapabilityCall,
        audio: ByteArray,
        fileName: String = "voice.wav",
        language: String = "tr",
    ): CapabilityResult<String> =
        withContext(Dispatchers.IO) {
            readyFailure(call)?.let { return@withContext it }
            val url =
                transcriptionUrl(call.spec.baseUrl)
                    ?: return@withContext CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED)
            val body = transcriptionBody(call.model, audio, fileName, language)
            val contentType = "multipart/form-data; boundary=$BOUNDARY"
            val exchanged = exchange(call, ExchangeRequest(url, body, contentType, MAX_TEXT_BYTES))
            exchanged.textResult { parseTranscription(it) }
        }

    suspend fun synthesize(
        call: CapabilityCall,
        text: String,
        voice: String = DEFAULT_VOICE,
    ): CapabilityResult<ByteArray> =
        withContext(Dispatchers.IO) {
            readyFailure(call)?.let { return@withContext it }
            val url =
                speechUrl(call.spec.baseUrl)
                    ?: return@withContext CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED)
            val body = speechBody(call.model, text, voice).toByteArray(Charsets.UTF_8)
            exchange(call, ExchangeRequest(url, body, "application/json", MAX_AUDIO_BYTES)).bytesResult()
        }

    suspend fun embed(
        call: CapabilityCall,
        texts: List<String>,
    ): CapabilityResult<List<List<Double>>> =
        withContext(Dispatchers.IO) {
            readyFailure(call)?.let { return@withContext it }
            val url =
                embeddingsUrl(call.spec.baseUrl)
                    ?: return@withContext CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED)
            val body = embeddingsBody(call.model, texts).toByteArray(Charsets.UTF_8)
            exchange(call, ExchangeRequest(url, body, "application/json", MAX_TEXT_BYTES)).textResult { text ->
                parseEmbeddings(text)?.takeIf { it.size == texts.size }
            }
        }

    /**
     * The image capability card's "Dene" (ROADMAP 3b-4): a cheap models-list request that validates the
     * endpoint and key. It never calls a generation endpoint, so testing can never create a paid image.
     */
    suspend fun probeImage(call: CapabilityCall): CapabilityResult<List<String>> {
        val ready = readyFailure(call)
        val started = System.currentTimeMillis()
        return when {
            ready != null -> ready
            ModelDiscovery.modelsUrl(call.spec.baseUrl) == null ->
                CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED)
            else ->
                when (val result = ModelDiscovery().fetch(call.spec, call.key)) {
                    is ModelCheckResult.Fetched ->
                        CapabilityResult.Ok(result.models, System.currentTimeMillis() - started)
                    is ModelCheckResult.Tested ->
                        CapabilityResult.Ok(emptyList(), System.currentTimeMillis() - started)
                    is ModelCheckResult.Failed ->
                        when (result.kind) {
                            ModelCheckFailure.AUTH ->
                                CapabilityResult.Failed(CapabilityFailure.AUTH, result.code, result.detail)
                            ModelCheckFailure.NETWORK ->
                                CapabilityResult.Failed(CapabilityFailure.NETWORK, result.code, result.detail)
                            ModelCheckFailure.INVALID_RESPONSE ->
                                CapabilityResult.Failed(CapabilityFailure.INVALID_RESPONSE, result.code, result.detail)
                            ModelCheckFailure.HTTP, ModelCheckFailure.REDIRECT ->
                                CapabilityResult.Failed(
                                    classifyFailure(result.code, result.detail, timedOut = false),
                                    result.code,
                                    result.detail,
                                )
                        }
                }
        }
    }

    private fun readyFailure(call: CapabilityCall): CapabilityResult.Failed? =
        when {
            call.spec.api != ProviderSpec.API_CHAT -> CapabilityResult.Failed(CapabilityFailure.UNSUPPORTED)
            call.spec.requiresKey && call.key.isNullOrBlank() -> CapabilityResult.Failed(CapabilityFailure.AUTH)
            else -> null
        }

    private data class ExchangeRequest(
        val url: String,
        val body: ByteArray,
        val contentType: String,
        val maxBytes: Int,
    )

    private class Exchange(
        val body: ByteArray?,
        val latencyMs: Long,
        val failed: CapabilityResult.Failed?,
    ) {
        fun <T> textResult(parse: (String) -> T?): CapabilityResult<T> {
            val text = body?.toString(Charsets.UTF_8)
            val value = text?.let(parse)
            return when {
                failed != null -> failed
                value == null -> CapabilityResult.Failed(CapabilityFailure.INVALID_RESPONSE)
                else -> CapabilityResult.Ok(value, latencyMs)
            }
        }

        fun bytesResult(): CapabilityResult<ByteArray> {
            val bytes = body?.takeIf { it.isNotEmpty() }
            return when {
                failed != null -> failed
                bytes == null -> CapabilityResult.Failed(CapabilityFailure.INVALID_RESPONSE)
                else -> CapabilityResult.Ok(bytes, latencyMs)
            }
        }
    }

    private fun exchange(
        call: CapabilityCall,
        request: ExchangeRequest,
    ): Exchange {
        val started = System.currentTimeMillis()
        var failure: CapabilityResult.Failed? = null
        val connection =
            try {
                openConnection(call, request)
            } catch (_: SocketTimeoutException) {
                failure = CapabilityResult.Failed(CapabilityFailure.TIMEOUT)
                null
            } catch (_: Exception) {
                failure = CapabilityResult.Failed(CapabilityFailure.NETWORK)
                null
            }
        if (connection == null) return Exchange(null, 0L, failure)
        return try {
            connection.outputStream.use { it.write(request.body) }
            val code = connection.responseCode
            if (code !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
                val errorBody =
                    runCatching { connection.errorStream?.use { readBounded(it, MAX_ERROR_BYTES) } }
                        .getOrNull()
                        ?.toString(Charsets.UTF_8)
                val failed = ModelDiscovery.failure(code, errorBody, connection.getHeaderField("Location"), call.key)
                val kind = classifyFailure(failed.code, failed.detail, timedOut = false)
                Exchange(null, 0L, CapabilityResult.Failed(kind, failed.code, failed.detail))
            } else {
                val response = readBounded(connection.inputStream, request.maxBytes)
                Exchange(response, System.currentTimeMillis() - started, null)
            }
        } catch (_: SocketTimeoutException) {
            Exchange(null, 0L, CapabilityResult.Failed(CapabilityFailure.TIMEOUT))
        } catch (_: IllegalStateException) {
            Exchange(null, 0L, CapabilityResult.Failed(CapabilityFailure.INVALID_RESPONSE))
        } catch (_: Exception) {
            Exchange(null, 0L, CapabilityResult.Failed(CapabilityFailure.NETWORK))
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(
        call: CapabilityCall,
        request: ExchangeRequest,
    ): HttpURLConnection =
        (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Content-Type", request.contentType)
            ModelDiscovery.requestHeaders(call.spec, call.key).forEach { (name, value) ->
                setRequestProperty(name, value)
            }
        }

    private fun readBounded(
        input: InputStream,
        limit: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) error("provider response too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val BOUNDARY = "ClaventCapabilityBoundary7MA4"
        const val DEFAULT_VOICE = "alloy"
        const val PROBE_TEXT = "test"
        private const val TIMEOUT_MS = 15_000
        private const val MAX_TEXT_BYTES = 1_048_576
        private const val MAX_AUDIO_BYTES = 8_388_608
        private const val MAX_ERROR_BYTES = 16_384
        private const val BUFFER_SIZE = 8_192
        private const val HTTP_SUCCESS_MIN = 200
        private const val HTTP_SUCCESS_MAX = 299
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val json = Json { ignoreUnknownKeys = true }
        private val quotaWords = listOf("quota", "insufficient", "balance", "billing", "credit")

        fun transcriptionUrl(baseUrl: String): String? = ModelDiscovery.endpointUrl(baseUrl, "audio/transcriptions")

        fun speechUrl(baseUrl: String): String? = ModelDiscovery.endpointUrl(baseUrl, "audio/speech")

        fun embeddingsUrl(baseUrl: String): String? = ModelDiscovery.endpointUrl(baseUrl, "embeddings")

        /** The speech request: model, the text to read and the provider voice. */
        fun speechBody(
            model: String,
            text: String,
            voice: String,
        ): String {
            val body =
                buildJsonObject {
                    put("model", model)
                    put("input", text)
                    put("voice", voice)
                    put("response_format", "mp3")
                }
            return json.encodeToString(JsonObject.serializer(), body)
        }

        /** The embeddings request: model and every text to embed, in order. */
        fun embeddingsBody(
            model: String,
            texts: List<String>,
        ): String {
            val body =
                buildJsonObject {
                    put("model", model)
                    putJsonArray("input") { texts.forEach { add(JsonPrimitive(it)) } }
                }
            return json.encodeToString(JsonObject.serializer(), body)
        }

        /** The transcription upload: model and language fields plus the audio file, as multipart parts. */
        fun transcriptionBody(
            model: String,
            audio: ByteArray,
            fileName: String,
            language: String,
        ): ByteArray {
            val safeName = fileName.filter { it.isLetterOrDigit() || it in "._-" }.ifBlank { "voice.wav" }
            val out = ByteArrayOutputStream()

            fun field(
                name: String,
                value: String,
            ) {
                out.write("--$BOUNDARY\r\n".toByteArray(Charsets.UTF_8))
                out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(Charsets.UTF_8))
                out.write(value.toByteArray(Charsets.UTF_8))
                out.write("\r\n".toByteArray(Charsets.UTF_8))
            }
            field("model", model)
            field("language", language)
            out.write("--$BOUNDARY\r\n".toByteArray(Charsets.UTF_8))
            val disposition = "Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n"
            out.write(disposition.toByteArray(Charsets.UTF_8))
            out.write("Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.UTF_8))
            out.write(audio)
            out.write("\r\n--$BOUNDARY--\r\n".toByteArray(Charsets.UTF_8))
            return out.toByteArray()
        }

        /** The transcript of a transcription answer, or null when the answer carries none. */
        fun parseTranscription(text: String): String? {
            val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            return (root?.get("text") as? JsonPrimitive)?.contentOrNull
        }

        /** The vectors of an embeddings answer in index order, or null when the answer is malformed. */
        fun parseEmbeddings(text: String): List<List<Double>>? {
            val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            val data = root?.get("data") as? JsonArray
            return data?.let(::embeddingRows)
        }

        private fun embeddingRows(data: JsonArray): List<List<Double>>? {
            val byIndex = sortedMapOf<Int, List<Double>>()
            val wellFormed =
                data.all { item ->
                    val obj = item as? JsonObject
                    val index = (obj?.get("index") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                    val embedding = obj?.get("embedding") as? JsonArray
                    val vector = embedding?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() }
                    val malformed =
                        listOf<Any?>(index, embedding, vector).any { it == null } ||
                            vector?.size != embedding?.size ||
                            index?.let { it in byIndex } == true
                    if (malformed) {
                        false
                    } else if (index != null && vector != null) {
                        byIndex[index] = vector
                        true
                    } else {
                        false
                    }
                }
            return if (wellFormed && data.isNotEmpty() && byIndex.keys == (0 until data.size).toSet()) {
                byIndex.values.toList()
            } else {
                null
            }
        }

        /** The HTTP failure kinds, from the status and the provider's cleaned reason. Timeout wins. */
        fun classifyFailure(
            code: Int?,
            detail: String?,
            timedOut: Boolean,
        ): CapabilityFailure {
            val reason = detail?.lowercase().orEmpty()
            return when {
                timedOut -> CapabilityFailure.TIMEOUT
                code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN -> CapabilityFailure.AUTH
                code == HTTP_TOO_MANY_REQUESTS ||
                    code == HTTP_BAD_REQUEST && quotaWords.any { it in reason } ->
                    CapabilityFailure.QUOTA
                code == null -> CapabilityFailure.NETWORK
                else -> CapabilityFailure.HTTP
            }
        }
    }
}
