package dev.clavent.apivault

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URISyntaxException

/**
 * ADR-0067 §2: a user-approved API service definition. The definition never carries a key:
 * unknown JSON fields are rejected fail-closed, so a smuggled `"apiKey"` cannot be stored.
 */
@Serializable
data class ServiceDefinition(
    val schema: Int = 1,
    val id: String,
    val name: String,
    val baseUrl: String,
    val auth: AuthStyle,
    val endpoints: List<Endpoint>,
    val response: ResponseShape = ResponseShape(),
    val limits: Limits = Limits(),
)

@Serializable
sealed interface AuthStyle {
    @Serializable
    @SerialName("query")
    data class Query(val name: String) : AuthStyle

    @Serializable
    @SerialName("header")
    data class Header(val name: String) : AuthStyle

    /** ADR-0076: a keyless service. The executor attaches nothing and skips the NO_KEY check. */
    @Serializable
    @SerialName("none")
    data object None : AuthStyle
}

@Serializable
data class Endpoint(
    val name: String,
    val method: String,
    val path: String,
    val query: List<String> = emptyList(),
    val params: Map<String, Param> = emptyMap(),
    /** ADR-0107: what a POST endpoint is asked, by name; every value is bounded by its [params] spec. Empty for GET. */
    val body: List<String> = emptyList(),
    /** How the [body] travels: [BODY_JSON] or [BODY_FORM]. */
    val bodyAs: String = BODY_JSON,
) {
    companion object {
        const val GET = "GET"
        const val POST = "POST"
        const val BODY_JSON = "json"
        const val BODY_FORM = "form"
    }
}

@Serializable
data class Param(
    val type: String,
    val pattern: String? = null,
    val min: Long? = null,
    val max: Long? = null,
    val values: List<String>? = null,
)

@Serializable
data class ResponseShape(
    val success: String? = null,
    val credits: String? = null,
    val data: String? = null,
)

@Serializable
data class Limits(
    val dailyRequests: Int = 100,
    val minIntervalMs: Long = 1000,
)

/**
 * Strict decoding plus the fixed validation rules of ADR-0067 §2/§3. A definition can never
 * widen the executor's allowlist: https-only, no userinfo/query/fragment, port 443 only,
 * the host is never an IP literal, endpoints are GET or a keyless POST that only asks (ADR-0107), and limits are clamped.
 * Error messages are structural (field names only) so a rejected definition can never echo a key.
 */
object ServiceDefinitions {
    const val MAX_PATTERN_LENGTH = 128
    const val MAX_ENDPOINTS = 64
    const val MAX_NAME_LENGTH = 100
    const val MAX_PATH_LENGTH = 512
    const val MIN_DAILY_REQUESTS = 1
    const val MAX_DAILY_REQUESTS = 1000
    const val MIN_INTERVAL_MS = 0L
    const val MAX_INTERVAL_MS = 60_000L
    const val SUPPORTED_SCHEMA = 1
    const val HTTPS_PORT = 443

    val strictJson: Json =
        Json {
            ignoreUnknownKeys = false
            isLenient = false
        }

    private val SLUG = Regex("^[a-z0-9][a-z0-9-]{1,40}$")
    private val HEADER_NAME = Regex("^[A-Za-z0-9-]{1,64}$")
    private val QUERY_NAME = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val FIELD_NAME = Regex("^[A-Za-z][A-Za-z0-9_-]{0,63}$")
    private val TEMPLATE = Regex("\\{([^{}]+)\\}")

    fun parse(json: String): Result<ServiceDefinition> =
        try {
            validate(strictJson.decodeFromString<ServiceDefinition>(json))
        } catch (e: SerializationException) {
            Result.failure(IllegalArgumentException("definition does not match the strict schema", e))
        }

    fun validate(def: ServiceDefinition): Result<ServiceDefinition> =
        try {
            Result.success(validateOrThrow(def))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }

    fun encode(def: ServiceDefinition): String = strictJson.encodeToString(def)

    fun isIpLiteralHost(host: String): Boolean {
        val lowered = host.lowercase()
        return lowered.contains(':') || lowered.all { it.isDigit() || it == '.' }
    }

    fun placeholdersOf(path: String): List<String> = TEMPLATE.findAll(path).map { it.groupValues[1] }.toList()

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)

    private fun validateOrThrow(def: ServiceDefinition): ServiceDefinition {
        if (def.schema != SUPPORTED_SCHEMA) fail("schema must be $SUPPORTED_SCHEMA")
        if (!SLUG.matches(def.id)) fail("id must be a slug of lowercase letters, digits and '-'")
        if (def.name.isBlank() || def.name.length > MAX_NAME_LENGTH || def.name.any { it.isISOControl() }) {
            fail("name is invalid")
        }
        val baseUrl = BaseUrlValidation.normalizeBaseUrl(def.baseUrl)
        validateAuth(def.auth)
        EndpointValidation.validateEndpoints(def)
        validateResponseShape(def.response)
        val limits =
            Limits(
                dailyRequests = def.limits.dailyRequests.coerceIn(MIN_DAILY_REQUESTS, MAX_DAILY_REQUESTS),
                minIntervalMs = def.limits.minIntervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS),
            )
        return def.copy(baseUrl = baseUrl, limits = limits)
    }

    private fun validateAuth(auth: AuthStyle) {
        when (auth) {
            is AuthStyle.Query -> if (!QUERY_NAME.matches(auth.name)) fail("query auth name is invalid")
            is AuthStyle.Header -> if (!HEADER_NAME.matches(auth.name)) fail("header auth name is invalid")
            is AuthStyle.None -> Unit
        }
    }

    private fun validateResponseShape(shape: ResponseShape) {
        listOf(shape.success, shape.credits, shape.data).forEach { field ->
            if (field != null && !FIELD_NAME.matches(field)) fail("response field name is invalid")
        }
    }
}

/** The §3 baseUrl rules: https, no userinfo/query/fragment, port 443, never an IP-literal host. */
internal object BaseUrlValidation {
    private const val MAX_HOST_LENGTH = 253

    private val HOST_LABEL = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    private val ENCODED_DANGER = listOf("%2e", "%2f", "%5c")

    fun normalizeBaseUrl(raw: String): String {
        val illegal = raw.any { it.isISOControl() || it.isWhitespace() || it == '\\' }
        if (illegal) fail("baseUrl contains illegal characters")
        val uri =
            try {
                URI(raw)
            } catch (e: URISyntaxException) {
                fail("baseUrl is not a valid URI", e)
            }
        if (!uri.scheme.equals("https", ignoreCase = true)) fail("baseUrl must use https")
        if (uri.userInfo != null) fail("baseUrl must not contain userinfo")
        if (uri.rawQuery != null) fail("baseUrl must not contain a query")
        if (uri.rawFragment != null) fail("baseUrl must not contain a fragment")
        if (uri.port != -1 && uri.port != ServiceDefinitions.HTTPS_PORT) fail("baseUrl port must be 443")
        val host = validateHost((uri.host ?: fail("baseUrl host is missing")).lowercase())
        val path = uri.rawPath.orEmpty()
        validatePathSegments(path)
        return "https://" + host + path.trimEnd('/')
    }

    fun validatePathSegments(path: String) {
        if (ENCODED_DANGER.any { it in path.lowercase() }) fail("path contains an encoded separator")
        if (path.split('/').any { it == ".." || it == "." }) fail("path contains a traversal segment")
        if ("//" in path) fail("path contains an empty segment")
    }

    private fun validateHost(host: String): String {
        if (ServiceDefinitions.isIpLiteralHost(host)) fail("baseUrl host must not be an IP literal")
        if (host == "localhost" || host.endsWith(".localhost")) fail("baseUrl host must not be localhost")
        if (host.length > MAX_HOST_LENGTH || host.split('.').any { !HOST_LABEL.matches(it) }) {
            fail("baseUrl host is invalid")
        }
        return host
    }

    private fun fail(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw IllegalArgumentException(message, cause)
}

/** The §2 endpoint rules: GET or a keyless, bounded POST, unique names, every placeholder/query name has a typed spec. */
internal object EndpointValidation {
    private const val MAX_ENUM_VALUES = 32
    private const val MAX_ENUM_VALUE_LENGTH = 64

    private val ENDPOINT_NAME = Regex("^[a-z][a-z0-9_]{0,63}$")
    private val PARAM_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,63}$")
    private val PARAM_TYPES = setOf("string", "integer", "date", "enum")

    fun validateEndpoints(def: ServiceDefinition) {
        if (def.endpoints.isEmpty()) fail("endpoints must not be empty")
        if (def.endpoints.size > ServiceDefinitions.MAX_ENDPOINTS) fail("too many endpoints")
        val names = def.endpoints.map { it.name }
        if (names.distinct().size != names.size) fail("duplicate endpoint name")
        def.endpoints.forEach { validateEndpoint(it, def.auth) }
    }

    private fun validateEndpoint(
        endpoint: Endpoint,
        auth: AuthStyle,
    ) {
        if (!ENDPOINT_NAME.matches(endpoint.name)) fail("endpoint name is invalid")
        if (endpoint.method != Endpoint.GET && endpoint.method != Endpoint.POST) fail("only GET and keyless POST endpoints are supported")
        val placeholders = validateEndpointPath(endpoint.path)
        validateQueryNames(endpoint, auth, placeholders)
        val used = placeholders.toSet() + endpoint.query.toSet() + endpoint.body.toSet()
        endpoint.params.forEach { (name, param) ->
            if (name !in used) fail("param is not used by the path, query or body")
            validateParam(name, param)
        }
        validateBody(endpoint, auth, placeholders)
        placeholders.forEach { if (it !in endpoint.params) fail("template placeholder has no param spec") }
    }

    /**
     * ADR-0107: a POST is a question put in the body. With a key it could act in the user's name, so it is keyless; and
     * nothing in it may be free text, so it cannot carry a message out.
     */
    private fun validateBody(
        endpoint: Endpoint,
        auth: AuthStyle,
        placeholders: List<String>,
    ) {
        if (endpoint.bodyAs != Endpoint.BODY_JSON && endpoint.bodyAs != Endpoint.BODY_FORM) fail("bodyAs must be json or form")
        if (endpoint.method == Endpoint.GET) {
            if (endpoint.body.isNotEmpty()) fail("a GET endpoint has no body")
            return
        }
        if (auth !is AuthStyle.None) fail("a POST endpoint is only allowed on a keyless service")
        if (endpoint.body.isEmpty()) fail("a POST endpoint needs body names")
        if (endpoint.body.distinct().size != endpoint.body.size) fail("duplicate body param")
        endpoint.body.forEach { name ->
            if (!PARAM_NAME.matches(name)) fail("body param name is invalid")
            if (name in placeholders || name in endpoint.query) fail("body param duplicates a path or query param")
        }
        (placeholders + endpoint.query + endpoint.body).forEach { name ->
            val param = endpoint.params[name] ?: fail("a POST param needs a spec")
            if (param.type == "string" && param.pattern == null) fail("a POST string param needs a pattern")
        }
    }

    private fun validateEndpointPath(path: String): List<String> {
        if (!path.startsWith("/")) fail("endpoint path must start with '/'")
        if (path.length > ServiceDefinitions.MAX_PATH_LENGTH) fail("endpoint path is too long")
        val illegalChar = path.any { it == '?' || it == '#' || it == '\\' } || path.any { it.isISOControl() }
        if (illegalChar) fail("endpoint path is invalid")
        BaseUrlValidation.validatePathSegments(path)
        val placeholders = ServiceDefinitions.placeholdersOf(path)
        val unbalanced =
            placeholders.size != path.count { it == '{' } || placeholders.size != path.count { it == '}' }
        if (unbalanced) fail("endpoint path has unbalanced template braces")
        placeholders.forEach { if (!PARAM_NAME.matches(it)) fail("template placeholder name is invalid") }
        return placeholders
    }

    private fun validateQueryNames(
        endpoint: Endpoint,
        auth: AuthStyle,
        placeholders: List<String>,
    ) {
        endpoint.query.forEach { name ->
            if (!PARAM_NAME.matches(name)) fail("query param name is invalid")
            if (name in placeholders) fail("query param duplicates a path placeholder")
            if (auth is AuthStyle.Query && auth.name == name) fail("query param collides with the auth param")
        }
        if (endpoint.query.distinct().size != endpoint.query.size) fail("duplicate query param")
        val placeholderClash = auth is AuthStyle.Query && auth.name in placeholders
        if (placeholderClash) fail("template placeholder collides with the auth param")
    }

    private fun validateParam(
        name: String,
        param: Param,
    ) {
        if (!PARAM_NAME.matches(name)) fail("param name is invalid")
        if (param.type !in PARAM_TYPES) fail("param type is not supported")
        param.pattern?.let { validatePattern(it) }
        when (param.type) {
            "enum" -> validateEnumParam(param)
            "integer" ->
                if (param.min != null && param.max != null && param.min > param.max) {
                    fail("integer param min exceeds max")
                }
            else -> validateUntypedParam(param)
        }
    }

    private fun validatePattern(pattern: String) {
        if (pattern.length > ServiceDefinitions.MAX_PATTERN_LENGTH) fail("param pattern is too long")
        if (pattern.any { it.isISOControl() }) fail("param pattern is invalid")
        try {
            Regex(pattern)
        } catch (e: IllegalArgumentException) {
            fail("param pattern does not compile", e)
        }
    }

    private fun validateUntypedParam(param: Param) {
        if (param.values != null) fail("values are only allowed for enum params")
        if (param.min != null || param.max != null) fail("min/max are only allowed for integer params")
    }

    private fun validateEnumParam(param: Param) {
        val values = param.values ?: fail("enum param needs values")
        if (values.isEmpty() || values.size > MAX_ENUM_VALUES) fail("enum param values are invalid")
        values.forEach { value ->
            val invalid =
                value.isEmpty() || value.length > MAX_ENUM_VALUE_LENGTH || value.any { it.isISOControl() }
            if (invalid) fail("enum param value is invalid")
        }
    }

    private fun fail(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw IllegalArgumentException(message, cause)
}
