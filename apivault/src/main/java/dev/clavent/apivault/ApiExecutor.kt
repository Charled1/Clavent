package dev.clavent.apivault

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Machine-readable failure kinds of the executor (ADR-0067 §5), mapped to tool error codes by the tools. */
enum class ApiErrorKind {
    INVALID_ARGUMENT,
    NOT_FOUND,
    NO_KEY,
    REFUSED,
    UNAVAILABLE,
    AUTH_FAILED,
    RATE_LIMITED,
    CREDITS_EXHAUSTED,
    DAILY_LIMIT,
    TOO_SOON,
    FAILED,
}

/**
 * A failed call. [message] never contains the key, the full URL or a query string;
 * [untrustedBody] carries either the truncated, redacted raw reply (unparsable/non-JSON)
 * or the provider's own `success:false` text (redacted), so tools can wrap it in
 * `<untrusted>` instead of trusting it as prose.
 */
class ApiException(
    val kind: ApiErrorKind,
    message: String,
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
    val untrustedBody: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

data class ApiResponse(
    val status: Int,
    val body: String,
    val creditsRemaining: Int?,
    val retryAfterMs: Long?,
)

/** The single exit point for provider calls (ADR-0067 §3); tools never build their own request. */
interface ApiExecutor {
    suspend fun call(
        serviceId: String,
        endpoint: String,
        params: Map<String, String>,
    ): Result<ApiResponse>
}

/** A fully-built request. Deliberately has no key field: the key only ever lives inside the URL/header value. */
data class ApiRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** Null for GET; the body of a POST otherwise (ADR-0107). */
    val body: String? = null,
)

data class ApiHttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
)

/** Injectable HTTP layer so tests run entirely against fakes (ADR-0067 test plan). */
fun interface ApiTransport {
    suspend fun send(request: ApiRequest): ApiHttpResponse
}

/** Injectable DNS so the allowlist is testable without a network. Re-run on every call (ADR-0067 §3). */
fun interface HostResolver {
    fun resolve(host: String): List<InetAddress>
}

object SystemHostResolver : HostResolver {
    override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

/**
 * The `HttpURLConnection` transport of ADR-0067 §9: redirects off, 10 s timeouts, the body is
 * capped at 1 MiB (+1 byte so the executor can detect the overflow), header names lowercased.
 */
object HttpUrlApiTransport : ApiTransport {
    private const val TIMEOUT_MS = 10_000
    private const val BUFFER_SIZE = 8192

    override suspend fun send(request: ApiRequest): ApiHttpResponse = withContext(Dispatchers.IO) { fetch(request) }

    private fun fetch(request: ApiRequest): ApiHttpResponse {
        val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.requestMethod = if (request.body == null) Endpoint.GET else Endpoint.POST
            request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            request.body?.let { body ->
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream =
                if (status >= HttpURLConnection.HTTP_BAD_REQUEST) connection.errorStream else connection.inputStream
            return ApiHttpResponse(status, responseHeaders(connection), readCapped(stream))
        } finally {
            connection.disconnect()
        }
    }

    private fun responseHeaders(connection: HttpURLConnection): Map<String, String> =
        connection.headerFields.entries
            .mapNotNull { (name, values) -> name?.lowercase()?.let { it to (values.firstOrNull().orEmpty()) } }
            .toMap()

    private fun readCapped(stream: InputStream?): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        var remaining = ApiLimits.MAX_BODY_BYTES + 1
        while (remaining > 0) {
            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            out.write(buffer, 0, read)
            remaining -= read
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}

/** Fixed safety bounds of ADR-0067 §3; a service definition can never widen them. */
internal object ApiLimits {
    const val MAX_BODY_BYTES = 1024 * 1024
    const val MAX_RAW_BODY_CHARS = 4096
    const val MAX_VALUE_LENGTH = 512
    const val MAX_PROVIDER_MESSAGE_CHARS = 500
    const val HTTP_OK_MIN = 200
    const val HTTP_OK_MAX = 299
    const val HTTP_MOVED_MIN = 300
    const val HTTP_MOVED_MAX = 399
    const val HTTP_UNAUTHORIZED = 401
    const val HTTP_FORBIDDEN = 403
    const val HTTP_PAYMENT = 402
    const val HTTP_TOO_MANY = 429
    const val HTTP_SERVER_MIN = 500
    const val MS_PER_SECOND = 1000L
    const val DEFAULT_RETRY_AFTER_MS = 60L * MS_PER_SECOND
    const val MAX_RETRY_AFTER_MS = 7L * 24L * 60L * 60L * MS_PER_SECOND
}

/**
 * Defense in depth (ADR-0067 §1): replaces the key value and `api_key=`-style secrets in any
 * output. The key is matched in its raw, percent-encoded and JSON-escaped forms too (V-4):
 * a provider that echoes the request URL or a JSON string back would otherwise leak the
 * encoded key past the raw-value replacement.
 */
object ApiRedaction {
    private val API_KEY_PATTERN = Regex("""(?i)api_key=[^&\s"']*""")

    fun redact(
        text: String,
        keyValue: String?,
        queryParamName: String? = null,
    ): String {
        var out = text
        if (!keyValue.isNullOrBlank()) {
            out = out.replace(keyValue, "[redacted]")
            val encoded = Regex(Regex.escape(ApiUrlEncoding.encode(keyValue)), RegexOption.IGNORE_CASE)
            out = encoded.replace(out, "[redacted]")
            val escaped = jsonEscaped(keyValue)
            if (escaped != keyValue) out = out.replace(escaped, "[redacted]")
        }
        out = API_KEY_PATTERN.replace(out, "api_key=[redacted]")
        if (!queryParamName.isNullOrBlank() && !queryParamName.equals("api_key", ignoreCase = true)) {
            val named = Regex("(?i)" + Regex.escape(queryParamName) + """=[^&\s"']*""")
            out = named.replace(out, queryParamName + "=[redacted]")
        }
        return out
    }

    /**
     * A copy of [cause] (and its chain) whose messages are redacted: transport exceptions can
     * carry the full request URL, query string included, and the raw cause must never reach a
     * log line (V-4). The exception type is reported as plain [IOException].
     */
    fun sanitizedCause(
        cause: Throwable?,
        keyValue: String?,
        queryParamName: String? = null,
    ): Throwable? =
        cause?.let {
            IOException(
                redact(it.message.orEmpty(), keyValue, queryParamName),
                sanitizedCause(it.cause, keyValue, queryParamName),
            )
        }

    /** The key as it appears inside a JSON string literal: quotes, backslashes and controls escaped. */
    private fun jsonEscaped(value: String): String =
        buildString(value.length) {
            value.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < CONTROL_CHAR_MAX) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
        }

    private const val CONTROL_CHAR_MAX = 0x20
}

/** Percent-encoding for path segments and query parts: everything but RFC 3986 unreserved is encoded. */
internal object ApiUrlEncoding {
    private const val HEX = "0123456789ABCDEF"
    private const val BYTE_MASK = 0xFF
    private const val HEX_MASK = 0xF
    private const val HEX_SHIFT = 4

    fun encode(value: String): String {
        val out = StringBuilder(value.length)
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val unsigned = byte.toInt() and BYTE_MASK
            val ch = unsigned.toChar()
            val unreserved =
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '.' || ch == '_' || ch == '~'
            if (unreserved) {
                out.append(ch)
            } else {
                out.append('%').append(HEX[unsigned shr HEX_SHIFT]).append(HEX[unsigned and HEX_MASK])
            }
        }
        return out.toString()
    }
}

/** `Retry-After` parsing (ADR-0067 §5): delta-seconds or HTTP-date; absent/invalid means 60 s; capped at 7 days. */
internal object ApiRetryAfter {
    fun parseMs(
        header: String?,
        nowMs: Long,
    ): Long {
        val trimmed = header?.trim().orEmpty()
        val seconds = trimmed.toLongOrNull()
        return when {
            seconds != null -> secondsToMs(seconds)
            trimmed.isEmpty() -> ApiLimits.DEFAULT_RETRY_AFTER_MS
            else -> dateToMs(trimmed, nowMs)
        }
    }

    private fun secondsToMs(seconds: Long): Long =
        if (seconds >= ApiLimits.MAX_RETRY_AFTER_MS / ApiLimits.MS_PER_SECOND) {
            ApiLimits.MAX_RETRY_AFTER_MS
        } else {
            (seconds * ApiLimits.MS_PER_SECOND).coerceAtLeast(0L)
        }

    private fun dateToMs(
        value: String,
        nowMs: Long,
    ): Long {
        val parsed =
            runCatching {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull()
        return parsed?.let { (it - nowMs).coerceIn(0L, ApiLimits.MAX_RETRY_AFTER_MS) }
            ?: ApiLimits.DEFAULT_RETRY_AFTER_MS
    }
}

/**
 * The fixed-rule executor of ADR-0067 §3/§4/§5. The host is pinned to the definition's baseUrl
 * host, every resolved address must be public, redirects are refused, the key is attached last
 * (after all local validation) and never travels in [ApiRequest] as its own field.
 *
 * Residual risk — DNS rebinding: the allowlist resolves the host and checks every address, then
 * `HttpURLConnection` resolves the same hostname again when connecting, so the checked result
 * and the connected result can differ (TOCTOU). What blocks a rebind to an internal address is
 * https on port 443 with hostname verification: an internal server rebound under the public
 * hostname cannot present a certificate valid for that hostname, so the TLS handshake fails
 * instead of exposing the local network. No IP pinning is done; the remaining risk is accepted
 * in ADR-0067 (the host is user-approved and shown in Settings).
 */
class DefaultApiExecutor(
    private val vault: PrefsApiVault,
    private val transport: ApiTransport = HttpUrlApiTransport,
    private val resolver: HostResolver = SystemHostResolver,
    private val audit: (String) -> Unit = {},
) : ApiExecutor {
    private val responseHandler = ApiResponseHandler(vault)
    private val preparer = ApiCallPreparer(vault, resolver)

    override suspend fun call(
        serviceId: String,
        endpoint: String,
        params: Map<String, String>,
    ): Result<ApiResponse> {
        val outcome = execute(serviceId, endpoint, params)
        audit(auditLine(serviceId, endpoint, outcome))
        return outcome
    }

    private suspend fun execute(
        serviceId: String,
        endpointName: String,
        params: Map<String, String>,
    ): Result<ApiResponse> =
        when (val prepared = preparer.prepare(serviceId, endpointName, params)) {
            is ApiCallPreparer.PreparedCall.Failed -> Result.failure(prepared.error)
            is ApiCallPreparer.PreparedCall.Ready -> performCall(prepared.def, prepared.endpoint, params, prepared.key)
        }

    private suspend fun performCall(
        def: ServiceDefinition,
        endpoint: Endpoint,
        params: Map<String, String>,
        key: String,
    ): Result<ApiResponse> {
        val url = ApiUrlBuilder.buildUrl(def, endpoint, params, key)
        val body = if (endpoint.method == Endpoint.POST) ApiBodyBuilder.build(endpoint, params) else null
        val headers = (def.auth as? AuthStyle.Header)?.let { mapOf(it.name to key) }.orEmpty() + ApiBodyBuilder.headers(endpoint)
        // The daily-cap/min-interval reservation already counted this call (V-5, in the preparer).
        val response =
            try {
                transport.send(ApiRequest(url, headers, body))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                val cause = ApiRedaction.sanitizedCause(e, key, (def.auth as? AuthStyle.Query)?.name)
                return Result.failure(ApiException(ApiErrorKind.UNAVAILABLE, "the request failed", cause = cause))
            }
        return responseHandler.handle(def, response, key)
    }

    private fun auditLine(
        serviceId: String,
        endpoint: String,
        outcome: Result<ApiResponse>,
    ): String {
        val ex = outcome.exceptionOrNull() as? ApiException
        val status = ex?.httpStatus ?: outcome.getOrNull()?.status ?: "-"
        val result = if (outcome.isSuccess) "OK" else ex?.kind?.name ?: "FAILED"
        return "api_call service=${auditToken(serviceId)} endpoint=${auditToken(endpoint)} " +
            "status=$status result=$result"
    }

    private fun auditToken(raw: String): String {
        return raw.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
    }
}

/**
 * ADR-0067 §5: maps one HTTP response onto an [ApiResponse] or a typed failure, persisting the
 * status/credits/Retry-After side effects. The body is redacted before it can leave the executor.
 */
internal class ApiResponseHandler(private val vault: PrefsApiVault) {
    fun handle(
        def: ServiceDefinition,
        response: ApiHttpResponse,
        key: String,
    ): Result<ApiResponse> {
        val status = response.status
        val headers = response.headers.mapKeys { it.key.lowercase() }
        return when {
            status in ApiLimits.HTTP_MOVED_MIN..ApiLimits.HTTP_MOVED_MAX ->
                Result.failure(
                    ApiException(
                        ApiErrorKind.REFUSED,
                        "the provider tried to redirect; redirects are not followed",
                        status,
                    ),
                )
            status == ApiLimits.HTTP_UNAUTHORIZED || status == ApiLimits.HTTP_FORBIDDEN -> {
                vault.usageCounters.recordStatus(def.id, ApiStatus.AUTH_FAILED)
                Result.failure(
                    ApiException(
                        ApiErrorKind.AUTH_FAILED,
                        if (def.auth is AuthStyle.None) {
                            "the provider rejected the request"
                        } else {
                            "the stored key was rejected; the user should check it in Settings"
                        },
                        status,
                    ),
                )
            }
            status == ApiLimits.HTTP_TOO_MANY -> rateLimited(def, headers, status)
            status == ApiLimits.HTTP_PAYMENT -> {
                vault.usageCounters.recordCredits(def.id, 0)
                Result.failure(
                    ApiException(ApiErrorKind.CREDITS_EXHAUSTED, "the provider reports no credits left", status),
                )
            }
            status >= ApiLimits.HTTP_SERVER_MIN ->
                Result.failure(ApiException(ApiErrorKind.UNAVAILABLE, "the provider is unavailable", status))
            status !in ApiLimits.HTTP_OK_MIN..ApiLimits.HTTP_OK_MAX ->
                Result.failure(ApiException(ApiErrorKind.FAILED, "the provider returned HTTP $status", status))
            else -> handleSuccess(def, headers, response, key)
        }
    }

    private fun rateLimited(
        def: ServiceDefinition,
        headers: Map<String, String>,
        status: Int,
    ): Result<ApiResponse> {
        val retryAfterMs = ApiRetryAfter.parseMs(headers["retry-after"], vault.nowMs())
        vault.usageCounters.recordRetryAfter(def.id, retryAfterMs)
        vault.usageCounters.recordStatus(def.id, ApiStatus.RATE_LIMITED)
        return Result.failure(
            ApiException(
                ApiErrorKind.RATE_LIMITED,
                "rate limited by the provider",
                status,
                retryAfterMs = retryAfterMs,
            ),
        )
    }

    private fun handleSuccess(
        def: ServiceDefinition,
        headers: Map<String, String>,
        response: ApiHttpResponse,
        key: String,
    ): Result<ApiResponse> {
        val tooLarge = response.body.toByteArray(Charsets.UTF_8).size > ApiLimits.MAX_BODY_BYTES
        val contentType = headers["content-type"].orEmpty().lowercase()
        val obj = parseJsonObject(response.body)
        val successField = def.response.success
        val successFalse =
            successField != null && (obj?.get(successField) as? JsonPrimitive)?.booleanOrNull == false
        val result: Result<ApiResponse> =
            when {
                tooLarge ->
                    Result.failure(ApiException(ApiErrorKind.UNAVAILABLE, "the response is too large", response.status))
                !contentType.contains("application/json") -> notJson(def, response, key)
                obj == null -> notJson(def, response, key)
                successFalse -> providerFailed(def, obj, response.status, key)
                else -> succeeded(def, obj, response, key)
            }
        return result
    }

    private fun parseJsonObject(body: String): JsonObject? {
        val parsed = runCatching { Json.parseToJsonElement(body) }.getOrNull()
        return parsed as? JsonObject
    }

    private fun notJson(
        def: ServiceDefinition,
        response: ApiHttpResponse,
        key: String,
    ): Result<ApiResponse> =
        Result.failure(
            ApiException(
                ApiErrorKind.UNAVAILABLE,
                "the response is not JSON",
                response.status,
                untrustedBody = truncateRedacted(response.body, def, key),
            ),
        )

    private fun providerFailed(
        def: ServiceDefinition,
        obj: JsonObject,
        status: Int,
        key: String,
    ): Result<ApiResponse> {
        val message =
            providerMessage(obj)?.let { ApiRedaction.redact(it, key, queryAuthName(def)) }
                ?.take(ApiLimits.MAX_PROVIDER_MESSAGE_CHARS)
        return Result.failure(
            ApiException(ApiErrorKind.FAILED, "the provider reported a failure", status, untrustedBody = message),
        )
    }

    private fun succeeded(
        def: ServiceDefinition,
        obj: JsonObject,
        response: ApiHttpResponse,
        key: String,
    ): Result<ApiResponse> {
        val credits = def.response.credits?.let { field -> (obj[field] as? JsonPrimitive)?.intOrNull }
        if (credits != null) vault.usageCounters.recordCredits(def.id, credits)
        if (credits != 0) vault.usageCounters.recordStatus(def.id, ApiStatus.OK)
        val body = ApiRedaction.redact(response.body, key, queryAuthName(def))
        return Result.success(ApiResponse(response.status, body, credits, null))
    }

    private fun providerMessage(obj: JsonObject): String? =
        MESSAGE_FIELDS.firstNotNullOfOrNull { field ->
            (obj[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
        }

    private fun truncateRedacted(
        body: String,
        def: ServiceDefinition,
        key: String,
    ): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val capped =
            if (bytes.size <= ApiLimits.MAX_RAW_BODY_CHARS) {
                body
            } else {
                String(bytes.copyOf(ApiLimits.MAX_RAW_BODY_CHARS), Charsets.UTF_8)
            }
        return ApiRedaction.redact(capped, key, queryAuthName(def))
    }

    private fun queryAuthName(def: ServiceDefinition): String? = (def.auth as? AuthStyle.Query)?.name

    private companion object {
        val MESSAGE_FIELDS = listOf("message", "error", "detail")
    }
}

/**
 * Local parameter validation (ADR-0067 §3): only defined parameters, typed values, and no
 * traversal/separator smuggling in path values. Runs before any counting or network access.
 */
internal object ApiParamValidation {
    private val PATH_FORBIDDEN = listOf("/", "\\", "&", "=", "#", "%")
    private val DATE_SHAPE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val STRICT_DATE: DateTimeFormatter =
        DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT)

    fun validateParams(
        def: ServiceDefinition,
        endpoint: Endpoint,
        params: Map<String, String>,
    ): ApiException? {
        val placeholders = ServiceDefinitions.placeholdersOf(endpoint.path)
        val allowed = placeholders.toSet() + endpoint.query.toSet() + endpoint.body.toSet()
        val collision = (def.auth as? AuthStyle.Query)?.name?.let { it in params } == true
        val error =
            when {
                collision -> "the auth param must not be supplied"
                params.keys.any { it !in allowed } -> "unknown parameter"
                placeholders.any { it !in params } -> "a required path parameter is missing"
                endpoint.body.any { it !in params && ApiBodyBuilder.onlyValue(endpoint.params[it]) == null } -> "a required body parameter is missing"
                else ->
                    params.entries.firstNotNullOfOrNull { (name, value) ->
                        validateValue(endpoint.params[name], inPath = name in placeholders, value = value)
                    }
            }
        return error?.let { ApiException(ApiErrorKind.INVALID_ARGUMENT, it) }
    }

    private fun validateValue(
        param: Param?,
        inPath: Boolean,
        value: String,
    ): String? {
        val basic = basicValueError(value, inPath)
        val typed = if (basic == null) typedValueError(param, value) else null
        val patterned = if (basic == null && typed == null) patternError(param, value) else null
        return basic ?: typed ?: patterned
    }

    private fun basicValueError(
        value: String,
        inPath: Boolean,
    ): String? =
        when {
            value.isEmpty() || value.length > ApiLimits.MAX_VALUE_LENGTH -> "parameter value has an invalid length"
            value.any { it.isISOControl() } -> "parameter value contains control characters"
            inPath && PATH_FORBIDDEN.any { it in value } -> "parameter value is not allowed in a path"
            inPath && ".." in value -> "parameter value is not allowed in a path"
            !inPath && "%2e" in value.lowercase() -> "parameter value is not allowed"
            else -> null
        }

    private fun typedValueError(
        param: Param?,
        value: String,
    ): String? =
        when (param?.type) {
            "integer" -> integerError(param, value)
            "date" -> if (isStrictDate(value)) null else "parameter value is not a valid date"
            "enum" -> if (value in param.values.orEmpty()) null else "parameter value is not an allowed value"
            else -> null
        }

    private fun integerError(
        param: Param,
        value: String,
    ): String? {
        val parsed = value.toLongOrNull()
        return when {
            parsed == null -> "parameter value is not an integer"
            param.min != null && parsed < param.min -> "parameter value is below its minimum"
            param.max != null && parsed > param.max -> "parameter value is above its maximum"
            else -> null
        }
    }

    private fun isStrictDate(value: String): Boolean =
        DATE_SHAPE.matches(value) &&
            runCatching { LocalDate.parse(value, STRICT_DATE) }.isSuccess

    private fun patternError(
        param: Param?,
        value: String,
    ): String? {
        val pattern = param?.pattern ?: return null
        return if (Regex(pattern).matches(value)) null else "parameter value does not match its pattern"
    }
}

/** What a POST endpoint is asked (ADR-0107): built only from validated values, in the order of the definition. */
internal object ApiBodyBuilder {
    /** The one value a spec leaves open (an enum of one word, or min = max): the app fills it in, the agent need not know it. */
    fun onlyValue(param: Param?): String? =
        when (param?.type) {
            "enum" -> param.values?.singleOrNull()
            "integer" -> param.min?.takeIf { it == param.max }?.toString()
            else -> null
        }

    /** The validated [params] in the definition's order; integers stay numbers in JSON. */
    fun build(
        endpoint: Endpoint,
        params: Map<String, String>,
    ): String {
        val values = endpoint.body.map { it to (params[it] ?: onlyValue(endpoint.params[it]).orEmpty()) }
        if (endpoint.bodyAs == Endpoint.BODY_FORM) {
            return values.joinToString("&") { (name, value) -> ApiUrlEncoding.encode(name) + "=" + ApiUrlEncoding.encode(value) }
        }
        return JsonObject(
            values.associate { (name, value) ->
                name to if (endpoint.params[name]?.type == "integer") JsonPrimitive(value.toLong()) else JsonPrimitive(value)
            },
        ).toString()
    }

    fun headers(endpoint: Endpoint): Map<String, String> =
        when {
            endpoint.method != Endpoint.POST -> emptyMap()
            endpoint.bodyAs == Endpoint.BODY_FORM -> mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json")
            else -> mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        }
}

/** URL assembly (ADR-0067 §3): the host is pinned to baseUrl; the key pair is appended last. */
internal object ApiUrlBuilder {
    private val TEMPLATE_REGEX = Regex("\\{([^{}]+)\\}")

    fun buildUrl(
        def: ServiceDefinition,
        endpoint: Endpoint,
        params: Map<String, String>,
        key: String,
    ): String {
        val baseUri = URI(def.baseUrl)
        val substituted =
            TEMPLATE_REGEX.replace(endpoint.path) { match ->
                ApiUrlEncoding.encode(params[match.groupValues[1]].orEmpty())
            }
        val path = baseUri.rawPath.orEmpty().trimEnd('/') + substituted
        val pairs =
            endpoint.query.mapNotNull { name ->
                params[name]?.let { ApiUrlEncoding.encode(name) + "=" + ApiUrlEncoding.encode(it) }
            }
        val keyPair =
            (def.auth as? AuthStyle.Query)?.let { ApiUrlEncoding.encode(it.name) + "=" + ApiUrlEncoding.encode(key) }
        val allPairs = pairs + listOfNotNull(keyPair)
        val query = allPairs.joinToString("&", prefix = if (allPairs.isEmpty()) "" else "?")
        return "https://" + baseUri.host + path + query
    }
}

/**
 * Every local check of ADR-0067 §3/§4 in order, as four stages (definition, host, key, reserve).
 * Only a Ready preparation may touch the network; the §4 counters are incremented by the atomic
 * reserve stage (V-5), after all validation — the key is read just before it, and is handed to
 * the executor only on success. The definition stage still checks the §4 gates first so an
 * over-cap call fails before any host resolution, with the reserve as the authoritative recheck.
 */
internal class ApiCallPreparer(
    private val vault: PrefsApiVault,
    private val resolver: HostResolver,
) {
    sealed interface PreparedCall {
        data class Ready(
            val def: ServiceDefinition,
            val endpoint: Endpoint,
            val key: String,
        ) : PreparedCall

        data class Failed(val error: ApiException) : PreparedCall
    }

    fun prepare(
        serviceId: String,
        endpointName: String,
        params: Map<String, String>,
    ): PreparedCall =
        when (val definition = findDefinition(serviceId, endpointName, params)) {
            is DefinitionStage.Failed -> PreparedCall.Failed(definition.error)
            is DefinitionStage.Found ->
                when (val host = resolveStage(definition.def)) {
                    is HostStage.Failed -> PreparedCall.Failed(host.error)
                    is HostStage.Found -> finishPrepare(definition, serviceId)
                }
        }

    /** The key and reserve stages, split out so [prepare] stays within one nesting level per stage. */
    private fun finishPrepare(
        definition: DefinitionStage.Found,
        serviceId: String,
    ): PreparedCall =
        when (val key = keyStage(definition.def.auth, serviceId)) {
            is KeyStage.Failed -> PreparedCall.Failed(key.error)
            is KeyStage.Found ->
                when (val denied = vault.usageCounters.tryReserveCall(definition.def)) {
                    null -> PreparedCall.Ready(definition.def, definition.endpoint, key.key)
                    else -> PreparedCall.Failed(denied)
                }
        }

    private sealed interface DefinitionStage {
        data class Found(
            val def: ServiceDefinition,
            val endpoint: Endpoint,
        ) : DefinitionStage

        data class Failed(val error: ApiException) : DefinitionStage
    }

    private fun findDefinition(
        serviceId: String,
        endpointName: String,
        params: Map<String, String>,
    ): DefinitionStage {
        val def = vault.service(serviceId)
        val validated = def?.let { ServiceDefinitions.validate(it).getOrNull() }
        val endpoint = validated?.endpoints?.firstOrNull { it.name == endpointName }
        val error: ApiException? =
            when {
                def == null -> ApiException(ApiErrorKind.NOT_FOUND, "unknown API service")
                validated == null ->
                    ApiException(ApiErrorKind.REFUSED, "the stored service definition is not allowed")
                endpoint == null -> ApiException(ApiErrorKind.NOT_FOUND, "unknown endpoint for this service")
                else ->
                    ApiParamValidation.validateParams(validated, endpoint, params)
                        ?: vault.usageCounters.checkCallAllowed(validated)
            }
        return when {
            error != null -> DefinitionStage.Failed(error)
            validated != null && endpoint != null -> DefinitionStage.Found(validated, endpoint)
            else -> DefinitionStage.Failed(refusedHost())
        }
    }

    private sealed interface HostStage {
        data class Found(val host: String) : HostStage

        data class Failed(val error: ApiException) : HostStage
    }

    private fun resolveStage(def: ServiceDefinition): HostStage {
        val host = URI(def.baseUrl).host
        val error: ApiException? =
            when {
                host == null || ServiceDefinitions.isIpLiteralHost(host) -> refusedHost()
                else -> resolvePublicly(host)
            }
        return when {
            error != null -> HostStage.Failed(error)
            host != null -> HostStage.Found(host)
            else -> HostStage.Failed(refusedHost())
        }
    }

    private sealed interface KeyStage {
        data class Found(val key: String) : KeyStage

        data class Failed(val error: ApiException) : KeyStage
    }

    private fun keyStage(
        auth: AuthStyle,
        serviceId: String,
    ): KeyStage {
        // ADR-0076: a keyless service attaches nothing, so there is no key to require or check.
        if (auth is AuthStyle.None) return KeyStage.Found("")
        val key = vault.keyValue(serviceId)
        val error: ApiException? =
            when {
                key == null -> ApiException(ApiErrorKind.NO_KEY, "no key is stored for this service")
                key.any { it.isISOControl() } -> ApiException(ApiErrorKind.REFUSED, "the stored key is not usable")
                else -> null
            }
        return when {
            error != null -> KeyStage.Failed(error)
            key != null -> KeyStage.Found(key)
            else -> KeyStage.Failed(ApiException(ApiErrorKind.NO_KEY, "no key is stored for this service"))
        }
    }

    private fun resolvePublicly(host: String): ApiException? {
        val addresses =
            try {
                resolver.resolve(host)
            } catch (e: IOException) {
                val cause = ApiRedaction.sanitizedCause(e, null, null)
                return ApiException(ApiErrorKind.UNAVAILABLE, "the service host could not be resolved", cause = cause)
            }
        return when {
            addresses.isEmpty() -> ApiException(ApiErrorKind.UNAVAILABLE, "the service host could not be resolved")
            addresses.any { !PublicAddresses.isPublic(it) } -> refusedHost()
            else -> null
        }
    }

    private fun refusedHost(): ApiException = ApiException(ApiErrorKind.REFUSED, "the service host is not allowed")
}
