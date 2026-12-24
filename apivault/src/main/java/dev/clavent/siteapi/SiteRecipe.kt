package dev.clavent.siteapi

import dev.clavent.apivault.ApiUrlEncoding
import dev.clavent.apivault.ServiceDefinitions
import kotlinx.serialization.Serializable
import java.time.LocalDate

/** OK: the recipe may be called. BROKEN: it stays on record until repaired, and calls are refused. */
@Serializable
enum class RecipeStatus { OK, BROKEN }

/** What a placeholder may hold: whole numbers in a range, ISO dates, one of listed words, or text matching a pattern. */
@Serializable
enum class ParamType { INTEGER, DATE, ENUM, TEXT }

@Serializable
data class RecipeParam(
    val name: String,
    val type: ParamType,
    val values: List<String> = emptyList(),
    val min: Long? = null,
    val max: Long? = null,
    /** Full-match pattern for TEXT parameters; free text is never accepted. */
    val pattern: String? = null,
)

@Serializable
enum class CheckKind { NON_BLANK, RANGE, DATE_ISO, PATTERN }

/** The one check a field must pass on every row before its value is served (ADR-0102 §2). */
@Serializable
data class FieldCheck(
    val kind: CheckKind,
    val min: Double? = null,
    val max: Double? = null,
    val pattern: String? = null,
)

/** A row field: [path] is relative to one row object. */
@Serializable
data class RecipeField(
    val name: String,
    val path: String,
    val type: FieldType,
    val check: FieldCheck,
    /** True when some rows have no value yet, e.g. the score of a match that has not started; the row then lacks the field. */
    val optional: Boolean = false,
)

/** The address. Always https on port 443; [query] values are literal text or one `{placeholder}`. */
@Serializable
data class RecipeRequest(
    val host: String,
    val path: String,
    val query: Map<String, String> = emptyMap(),
    /**
     * Which part of the answer holds the data: empty for a JSON answer, `script:<id or number>` for JSON inside
     * the page's HTML, `table:<number>` for a plain table (its headers become the field names).
     */
    val part: String = "",
)

/** The shape of the good answers so far (numbers keep the widest range seen): what a repair compares candidates against. */
@Serializable
data class ShapeField(
    val name: String,
    val type: FieldType,
    val min: Double? = null,
    val max: Double? = null,
)

/** The version before the current one, kept so the agent can undo a repair. */
@Serializable
data class RecipeSnapshot(
    val version: Int,
    val request: RecipeRequest,
    val params: List<RecipeParam>,
    val sample: Map<String, String>,
    val rowsPath: String,
    val fields: List<RecipeField>,
    val shape: List<ShapeField>,
    val savedAt: Long,
    val note: String = "",
)

@Serializable
data class SiteRecipe(
    val id: String,
    val name: String,
    val pageUrl: String,
    val request: RecipeRequest,
    val params: List<RecipeParam> = emptyList(),
    /** The values the last good call used; a repair turns an observed address back into placeholders with them. */
    val sample: Map<String, String> = emptyMap(),
    val rowsPath: String = "",
    val fields: List<RecipeField>,
    /** How long a fetched answer may be served from memory before the address is asked again. */
    val freshSeconds: Long = DEFAULT_FRESH_SECONDS,
    /** Calls per local day for this recipe; the per-host minimum gap applies on top. */
    val dailyCap: Int = DEFAULT_DAILY_CAP,
    val note: String = "",
    val version: Int = 1,
    /** Epoch millis of the last answer that passed every check. */
    val lastGood: Long? = null,
    val status: RecipeStatus = RecipeStatus.OK,
    val brokenReason: String = "",
    val shape: List<ShapeField> = emptyList(),
    val previous: RecipeSnapshot? = null,
    /** Consecutive failed calls. A changed answer starts a repair at once, network trouble only from the second on. */
    val failures: Int = 0,
    val lastFailure: String = "",
    /** The repairs tried since the last good answer, and when the last one ran (epoch millis). */
    val repairTries: Int = 0,
    val lastRepairAt: Long? = null,
) {
    companion object {
        const val DEFAULT_FRESH_SECONDS = 900L
        const val DEFAULT_DAILY_CAP = 48
    }
}

/** Validation of recipe definitions and of the values a call is given (ADR-0102 §2). */
object SiteRecipeRules {
    const val MAX_NOTE = 300
    const val MAX_FIELDS = 24
    const val MAX_PARAMS = 8
    const val MAX_VALUE_CHARS = 64
    const val MIN_FRESH = 60L
    const val MAX_FRESH = 86_400L
    const val MAX_DAILY_CAP = 500
    private const val MAX_NAME = 80
    private const val MAX_QUERY_VALUE = 200
    private const val MAX_ENUM = 50

    private val ID = Regex("[a-z][a-z0-9_]{1,39}")
    private val PARAM_NAME = Regex("[a-z][a-zA-Z0-9_]{0,31}")
    private val FIELD_NAME = Regex("[a-z][a-zA-Z0-9_]{0,31}")
    private val QUERY_KEY = Regex("[A-Za-z0-9_\\-.\\[\\]]{1,40}")
    private val PART = Regex("|script:[A-Za-z0-9_\\-]{1,60}|table:[0-9]{1,2}")
    private val HOST = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+")
    private val PLACEHOLDER = Regex("\\{([a-z][a-zA-Z0-9_]{0,31})}")
    private val INTEGER = Regex("-?\\d{1,12}")
    private val ISO_DAY = Regex("\\d{4}-\\d{2}-\\d{2}")

    /** Every problem in [recipe], each a short English sentence the agent can act on; empty when valid. */
    fun validate(recipe: SiteRecipe): List<String> {
        val errors = mutableListOf<String>()
        if (!ID.matches(recipe.id)) errors += "id must be 2-40 lowercase letters, digits or underscores, starting with a letter"
        if (recipe.name.isEmpty() || recipe.name.length > MAX_NAME || recipe.name.any { it.isISOControl() }) {
            errors += "name must be 1-$MAX_NAME printable characters"
        }
        if (recipe.note.length > MAX_NOTE) errors += "note is longer than $MAX_NOTE characters"
        if (recipe.freshSeconds !in MIN_FRESH..MAX_FRESH) errors += "freshness must be $MIN_FRESH-$MAX_FRESH seconds"
        if (recipe.dailyCap !in 1..MAX_DAILY_CAP) errors += "daily calls must be 1-$MAX_DAILY_CAP"
        errors += SiteBoundary.checkPageUrl(recipe.pageUrl)?.let { listOf(it) }.orEmpty()
        errors += validateRequest(recipe)
        errors += validateParams(recipe.params)
        errors += validateFields(recipe)
        errors += placeholderErrors(recipe)
        return errors
    }

    private fun validateRequest(recipe: SiteRecipe): List<String> {
        val request = recipe.request
        val errors = mutableListOf<String>()
        if (!HOST.matches(request.host) || ServiceDefinitions.isIpLiteralHost(request.host)) {
            errors += "request host must be a plain host name (no IP address, port or user part)"
        }
        if (!request.path.startsWith("/") || request.path.length > SitePath.MAX_LENGTH) {
            errors += "request path must start with / and stay under ${SitePath.MAX_LENGTH} characters"
        }
        if (request.path.contains("..") || request.path.any { it == '?' || it == '#' || it.isWhitespace() }) {
            errors += "request path may not contain dot segments, query or fragment marks, or spaces"
        }
        if (!PART.matches(request.part)) errors += "part must be empty, script:<id or number> or table:<number>"
        for ((key, value) in request.query) {
            if (!QUERY_KEY.matches(key)) errors += "query key '$key' is not a plain name"
            if (SiteBoundary.isSecretName(key)) errors += "query key '$key' looks like a secret; recipes never hold secrets"
            if (value.length > MAX_QUERY_VALUE) errors += "query value for '$key' is too long"
            if (!value.contains('{') && SiteBoundary.looksLikeToken(value)) {
                errors += "query value for '$key' looks like a token or session; recipes never hold secrets"
            }
        }
        return errors
    }

    private fun validateParams(params: List<RecipeParam>): List<String> {
        val errors = mutableListOf<String>()
        if (params.size > MAX_PARAMS) errors += "at most $MAX_PARAMS parameters"
        if (params.map { it.name }.toSet().size != params.size) errors += "parameter names must be unique"
        for (param in params) {
            if (!PARAM_NAME.matches(param.name)) errors += "parameter name '${param.name}' is not a plain name"
            if (SiteBoundary.isSecretName(param.name)) errors += "parameter '${param.name}' looks like a secret; recipes never hold secrets"
            when (param.type) {
                ParamType.INTEGER ->
                    if (param.min == null || param.max == null || param.min > param.max) {
                        errors += "integer parameter '${param.name}' needs a min and max with min <= max"
                    }
                ParamType.ENUM ->
                    if (param.values.isEmpty() || param.values.size > MAX_ENUM || param.values.any { it.isEmpty() }) {
                        errors += "enum parameter '${param.name}' needs 1-$MAX_ENUM non-empty values"
                    }
                ParamType.TEXT -> {
                    val pattern = param.pattern
                    if (pattern == null || runCatching { Regex(pattern) }.isFailure) {
                        errors += "text parameter '${param.name}' needs a valid pattern; free text is not accepted"
                    }
                }
                ParamType.DATE -> Unit
            }
        }
        return errors
    }

    private fun validateFields(recipe: SiteRecipe): List<String> {
        val errors = mutableListOf<String>()
        if (recipe.fields.isEmpty() || recipe.fields.size > MAX_FIELDS) errors += "a recipe needs 1-$MAX_FIELDS fields"
        if (recipe.fields.map { it.name }.toSet().size != recipe.fields.size) errors += "field names must be unique"
        if (recipe.fields.isNotEmpty() && recipe.fields.all { it.optional }) errors += "at least one field must not be optional"
        if (SitePath.parseRows(recipe.rowsPath) == null) errors += "rows path '${recipe.rowsPath}' is not a plain path"
        for (field in recipe.fields) {
            if (!FIELD_NAME.matches(field.name)) errors += "field name '${field.name}' is not a plain name"
            if (SitePath.parse(field.path)?.isEmpty() != false) errors += "field '${field.name}' needs a path inside the row"
            errors += checkErrors(field)
        }
        return errors
    }

    /** One check per field, and it must fit the field's type. */
    private fun checkErrors(field: RecipeField): List<String> {
        val check = field.check
        val fits =
            when (field.type) {
                FieldType.NUMBER -> check.kind == CheckKind.RANGE
                FieldType.DATE -> check.kind == CheckKind.DATE_ISO
                FieldType.TEXT -> check.kind == CheckKind.NON_BLANK || check.kind == CheckKind.PATTERN
            }
        if (!fits) return listOf("field '${field.name}' needs a check that fits its type (number: range, date: date_iso, text: non_blank or pattern)")
        return when (check.kind) {
            CheckKind.RANGE ->
                if (check.min == null || check.max == null || check.min > check.max) {
                    listOf("field '${field.name}' range needs min <= max")
                } else {
                    emptyList()
                }
            CheckKind.PATTERN ->
                if (check.pattern == null || runCatching { Regex(check.pattern) }.isFailure) {
                    listOf("field '${field.name}' pattern is not a valid expression")
                } else {
                    emptyList()
                }
            CheckKind.NON_BLANK, CheckKind.DATE_ISO -> emptyList()
        }
    }

    /** Placeholders in the path and query must be declared, and every declared parameter must be used. */
    private fun placeholderErrors(recipe: SiteRecipe): List<String> {
        val used = mutableSetOf<String>()
        val texts = listOf(recipe.request.path) + recipe.request.query.values
        for (text in texts) {
            PLACEHOLDER.findAll(text).forEach { used += it.groupValues[1] }
            if (text.count { it == '{' } != PLACEHOLDER.findAll(text).count()) {
                return listOf("placeholders must look like {name} with a plain name")
            }
        }
        val declared = recipe.params.map { it.name }.toSet()
        val errors = mutableListOf<String>()
        (used - declared).sorted().forEach { errors += "placeholder {$it} has no parameter" }
        (declared - used).sorted().forEach { errors += "parameter '$it' is not used in the request" }
        return errors
    }

    /**
     * Values for one call: every declared parameter exactly once, typed by its declaration. Returns the
     * problems (empty when all values are fine).
     */
    fun checkValues(
        recipe: SiteRecipe,
        values: Map<String, String>,
    ): List<String> {
        val errors = mutableListOf<String>()
        val declared = recipe.params.map { it.name }.toSet()
        (values.keys - declared).sorted().forEach { errors += "unknown parameter '$it'" }
        for (param in recipe.params) {
            val value = values[param.name]
            if (value == null) {
                errors += "parameter '${param.name}' is required"
                continue
            }
            if (value.length > MAX_VALUE_CHARS) {
                errors += "parameter '${param.name}' is too long"
                continue
            }
            if (value == "." || value == ".." || !valueFits(param, value)) errors += "parameter '${param.name}' does not fit its declaration"
        }
        return errors
    }

    internal fun valueFits(
        param: RecipeParam,
        value: String,
    ): Boolean =
        when (param.type) {
            ParamType.INTEGER -> INTEGER.matches(value) && value.toLong() in param.min!!..param.max!!
            ParamType.DATE -> ISO_DAY.matches(value) && runCatching { LocalDate.parse(value) }.isSuccess
            ParamType.ENUM -> value in param.values
            ParamType.TEXT -> Regex(param.pattern!!).matches(value)
        }

    /**
     * The address of one call with [values] filled in, each value percent-encoded. Only call after
     * [checkValues] passed; a placeholder without a value stays as it is and is refused by the boundary.
     */
    fun buildUrl(
        recipe: SiteRecipe,
        values: Map<String, String>,
    ): String {
        fun fill(text: String): String = PLACEHOLDER.replace(text) { m -> values[m.groupValues[1]]?.let { ApiUrlEncoding.encode(it) } ?: m.value }
        val query =
            recipe.request.query.entries.joinToString("&") { (key, value) -> "$key=${fill(value)}" }
        val base = "https://${recipe.request.host}${fill(recipe.request.path)}"
        return if (query.isEmpty()) base else "$base?$query"
    }
}
