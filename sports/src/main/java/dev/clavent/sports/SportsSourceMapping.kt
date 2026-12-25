package dev.clavent.sports

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * ADR-0076: which vault service endpoint feeds which sport/league, and how its JSON fields map onto
 * the app's Game/Standing/Team model. This is app-local data: the agent may create, change and delete
 * it without a card (audit-logged), the user can see and delete it in Spor settings, and it can never
 * widen the executor's allowlist — every fetch still goes through `ApiExecutor`.
 */
@Serializable
data class SportsSourceMapping(
    val schema: Int = 1,
    val id: String,
    val serviceId: String,
    val sport: String,
    val leagueId: String? = null,
    val customLeagueName: String? = null,
    val games: CapabilityBinding? = null,
    val standings: CapabilityBinding? = null,
    val summary: CapabilityBinding? = null,
    val teams: CapabilityBinding? = null,
) {
    /** The catalog id for a catalog binding, or a stable `custom.<mappingId>` for a custom league. */
    val resolvedLeagueId: String get() = leagueId ?: "custom.$id"

    val sportEnum: Sport? get() = Sport.byKey(sport)

    fun toLeague(): League? {
        val s = sportEnum ?: return null
        return leagueId?.let { Leagues.byId(it) }
            ?: customLeagueName?.let {
                League(resolvedLeagueId, s, Region.INT, it, Source.NONE, resolvedLeagueId)
            }
    }
}

/** One capability (games/standings/summary/teams): a vault endpoint, fixed params and a field map. */
@Serializable
data class CapabilityBinding(
    val endpoint: String,
    val params: Map<String, String> = emptyMap(),
    /** Path to the array of items (events, groups, teams, stats); null or "" means the document root. */
    val items: String? = null,
    /** Standings only: path inside each group element to its rows array. */
    val rows: String? = null,
    /** Standings only: path inside each group element to the group name. */
    val group: String? = null,
    val fields: Map<String, String> = emptyMap(),
    /** Games only: provider state values per app state — keys `live`, `final`, `scheduled`. */
    val stateValues: Map<String, List<String>> = emptyMap(),
)

/** The last fetch outcome of one mapping, shown in Spor settings. Never carries a response body. */
@Serializable
data class MappingFetchStatus(
    val status: String,
    val count: Int = 0,
    val atMs: Long = 0,
)

/**
 * Strict decoding plus fixed validation (ADR-0076): known target fields only, documented
 * date/gameId templates only, and hard size limits. Error messages name fields only, so a rejected
 * mapping can never echo a secret value.
 */
object SportsSourceMappings {
    const val MAX_PARAMS = 16
    const val MAX_FIELDS = 24
    const val MAX_PARAM_VALUE_LENGTH = 256
    const val MAX_STATE_VALUES = 16
    const val MAX_STATE_VALUE_LENGTH = 64
    const val MAX_CUSTOM_LEAGUE_NAME = 80
    const val SCHEMA = 1

    val json: Json =
        Json {
            ignoreUnknownKeys = false
            isLenient = false
        }

    private val SLUG = Regex("^[a-z0-9][a-z0-9-]{1,40}$")
    private val ENDPOINT_NAME = Regex("^[a-z][a-z0-9_]{0,63}$")
    private val PARAM_NAME = Regex("^[A-Za-z][A-Za-z0-9_]{0,63}$")
    private val TEMPLATE = Regex("\\{[^{}]*\\}")
    private val DATE_TEMPLATES = setOf("{date:yyyyMMdd}", "{date:yyyy-MM-dd}")
    private val STATE_KEYS = setOf("live", "final", "scheduled")

    val GAME_FIELDS =
        setOf(
            "id", "state", "start", "clock", "period", "tv",
            "home.teamId", "home.name", "home.abbr", "home.score",
            "away.teamId", "away.name", "away.abbr", "away.score",
        )
    val STANDING_FIELDS =
        setOf("rank", "teamId", "name", "played", "points", "diff", "note", "group")
    val TEAM_FIELDS = setOf("id", "name", "abbr")
    val SUMMARY_FIELDS = setOf("label", "home", "away")

    fun parse(raw: String): Result<SportsSourceMapping> =
        try {
            validate(json.decodeFromString<SportsSourceMapping>(raw))
        } catch (e: SerializationException) {
            Result.failure(IllegalArgumentException("mapping does not match the strict schema", e))
        }

    fun validate(mapping: SportsSourceMapping): Result<SportsSourceMapping> =
        try {
            Result.success(validateOrThrow(mapping))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }

    fun encode(mapping: SportsSourceMapping): String = json.encodeToString(mapping)

    private fun validateOrThrow(mapping: SportsSourceMapping): SportsSourceMapping {
        if (mapping.schema != SCHEMA) fail("mapping schema must be $SCHEMA")
        val slugMessage = "must be a slug of lowercase letters, digits and '-'"
        if (!SLUG.matches(mapping.id)) fail("mapping id $slugMessage")
        if (!SLUG.matches(mapping.serviceId)) fail("serviceId $slugMessage")
        val sport = mapping.sportEnum ?: fail("unknown sport")
        validateLeagueBinding(mapping, sport)
        val games = mapping.games ?: fail("a games capability is required")
        validateBinding("games", games, GAME_FIELDS, setOf("id", "home.name", "away.name", "start"))
        mapping.standings?.let {
            validateBinding("standings", it, STANDING_FIELDS, setOf("rank", "name"))
            validateStandings(it)
        }
        mapping.teams?.let { validateBinding("teams", it, TEAM_FIELDS, setOf("name")) }
        mapping.summary?.let {
            validateBinding("summary", it, SUMMARY_FIELDS, setOf("label", "home", "away"))
        }
        return mapping
    }

    private fun validateLeagueBinding(
        mapping: SportsSourceMapping,
        sport: Sport,
    ) {
        val id = mapping.leagueId
        val custom = mapping.customLeagueName
        when {
            id != null && custom != null -> fail("give either leagueId or customLeagueName, not both")
            id == null && custom == null -> fail("give a leagueId or a customLeagueName")
            id != null -> {
                val league = Leagues.byId(id) ?: fail("unknown league id")
                if (league.sport != sport) fail("leagueId belongs to a different sport")
            }
            custom != null -> {
                val tooLong = custom.length > MAX_CUSTOM_LEAGUE_NAME
                if (custom.isBlank() || tooLong || custom.any { it.isISOControl() }) {
                    fail("customLeagueName is invalid")
                }
            }
        }
    }

    private fun validateBinding(
        capability: String,
        binding: CapabilityBinding,
        knownFields: Set<String>,
        requiredFields: Set<String>,
    ) {
        if (!ENDPOINT_NAME.matches(binding.endpoint)) fail("$capability endpoint name is invalid")
        validateParams(capability, binding.params)
        if (binding.fields.size > MAX_FIELDS) fail("$capability field map is too large")
        binding.fields.forEach { (field, path) ->
            if (field !in knownFields) fail("$capability field is not a known target field: $field")
            SportsJsonPaths.validatePath(path)
        }
        requiredFields.forEach { if (it !in binding.fields) fail("$capability needs a path for $it") }
        binding.items?.let { SportsJsonPaths.validatePath(it) }
        if (capability != "standings" && (binding.rows != null || binding.group != null)) {
            fail("rows/group are only allowed for standings")
        }
        if (capability != "games" && binding.stateValues.isNotEmpty()) {
            fail("stateValues are only allowed for games")
        }
        if (capability == "games") {
            validateStateValues(binding.stateValues)
        }
    }

    private fun validateStandings(binding: CapabilityBinding) {
        binding.rows?.let { SportsJsonPaths.validatePath(it) }
        binding.group?.let { SportsJsonPaths.validatePath(it) }
        if (binding.rows != null && binding.items == null) fail("standings rows needs an items path")
    }

    private fun validateParams(
        capability: String,
        params: Map<String, String>,
    ) {
        if (params.size > MAX_PARAMS) fail("$capability has too many params")
        params.forEach { (name, value) ->
            if (!PARAM_NAME.matches(name)) fail("param name is invalid")
            val badLength = value.length > MAX_PARAM_VALUE_LENGTH
            if (badLength || value.any { it.isISOControl() }) fail("param value is invalid")
            val templates = TEMPLATE.findAll(value).map { it.value }.toList()
            val opens = value.count { it == '{' }
            val closes = value.count { it == '}' }
            if (templates.size != opens || templates.size != closes) {
                fail("param value has unbalanced template braces")
            }
            val allowed =
                when (capability) {
                    "games" -> DATE_TEMPLATES
                    "summary" -> setOf("{gameId}")
                    else -> emptySet()
                }
            if (templates.any { it !in allowed }) fail("param value uses an unsupported template")
        }
    }

    private fun validateStateValues(values: Map<String, List<String>>) {
        values.forEach { (key, list) ->
            if (key !in STATE_KEYS) fail("stateValues key is invalid")
            if (list.isEmpty() || list.size > MAX_STATE_VALUES) fail("stateValues list size is invalid")
            list.forEach { value ->
                val tooLong = value.length > MAX_STATE_VALUE_LENGTH
                if (value.isBlank() || tooLong || value.any { it.isISOControl() }) {
                    fail("stateValues value is invalid")
                }
            }
        }
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)
}

/** The small safe path syntax (dot keys, `[n]`, `[*]`) and extraction over a parsed document. */
object SportsJsonPaths {
    const val MAX_PATH_LENGTH = 256
    const val MAX_PATH_DEPTH = 8
    private const val MAX_INDEX = 10_000L

    private val SEGMENT = Regex("^([A-Za-z_][A-Za-z0-9_-]*)?((\\[(0|[1-9][0-9]*|\\*)\\])*)$")
    private val BRACKET = Regex("\\[(0|[1-9][0-9]*|\\*)\\]")

    fun validatePath(path: String) {
        if (path.isEmpty()) return
        if (path.length > MAX_PATH_LENGTH) fail("path is too long")
        if (path.any { it.isISOControl() || it.isWhitespace() }) fail("path is invalid")
        val segments = path.split('.')
        if (segments.size > MAX_PATH_DEPTH) fail("path is too deep")
        segments.forEach { segment -> validateSegment(segment) }
    }

    private fun validateSegment(segment: String) {
        if (segment.isEmpty()) fail("path is invalid")
        val match = SEGMENT.matchEntire(segment) ?: fail("path segment is invalid")
        BRACKET.findAll(match.groupValues[2]).forEach { found ->
            val index = found.groupValues[1]
            if (index != "*" && index.toLong() > MAX_INDEX) fail("path index is too large")
        }
    }

    internal sealed interface Segment {
        data class Key(val name: String) : Segment

        data class Index(val index: Int) : Segment

        data object Wildcard : Segment
    }

    internal fun segments(path: String): List<Segment> {
        if (path.isEmpty()) return emptyList()
        val out = mutableListOf<Segment>()
        path.split('.').forEach { segment ->
            val keyEnd = segment.indexOf('[')
            val key = if (keyEnd < 0) segment else segment.substring(0, keyEnd)
            if (key.isNotEmpty()) out += Segment.Key(key)
            BRACKET.findAll(segment).forEach { match ->
                val inside = match.groupValues[1]
                out += if (inside == "*") Segment.Wildcard else Segment.Index(inside.toInt())
            }
        }
        return out
    }

    /** Every element the path selects; a wildcard fans out over an array. */
    fun extractAll(
        root: JsonElement,
        path: String,
    ): List<JsonElement> {
        var current = listOf(root)
        for (segment in segments(path)) {
            current =
                current.flatMap { element ->
                    when (segment) {
                        is Segment.Key -> listOfNotNull((element as? JsonObject)?.get(segment.name))
                        is Segment.Index -> listOfNotNull((element as? JsonArray)?.getOrNull(segment.index))
                        is Segment.Wildcard -> (element as? JsonArray)?.toList().orEmpty()
                    }
                }
            if (current.isEmpty()) break
        }
        return current
    }

    fun extract(
        root: JsonElement,
        path: String,
    ): JsonElement? = extractAll(root, path).firstOrNull()

    /** The integer at [path], accepting JSON numbers and numeric strings, or null. */
    fun intAt(
        root: JsonElement,
        path: String,
    ): Int? {
        val text = scalar(root, path) ?: return null
        return text.toIntOrNull() ?: text.toDoubleOrNull()?.toInt()
    }

    /** The scalar text at [path] (numbers and booleans use their JSON text), or null. */
    fun scalar(
        root: JsonElement,
        path: String,
    ): String? {
        val element = extract(root, path) as? JsonPrimitive
        return element?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    }

    /**
     * The items at [path]: the array's elements, or the selected elements themselves for a `[*]` path.
     * Null when the path selects nothing (a wrong path is a clear error, never fake data); an empty
     * list when it selects an empty array.
     */
    fun items(
        root: JsonElement,
        path: String?,
    ): List<JsonElement>? {
        val resolved = path.orEmpty()
        val selected = if (resolved.isEmpty()) listOf(root) else extractAll(root, resolved)
        return when {
            resolved.isEmpty() -> (root as? JsonArray)?.toList()
            selected.isEmpty() -> null
            else -> selected.flatMap { element -> (element as? JsonArray)?.toList() ?: listOf(element) }
        }
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)
}

/** Fixed-param rendering (ADR-0076): only the documented templates are substituted. */
object SportsMappingParams {
    fun render(
        binding: CapabilityBinding,
        date: LocalDate? = null,
        gameId: String? = null,
    ): Map<String, String> =
        binding.params.mapValues { (_, value) ->
            var out = value
            if (date != null) {
                val compact = DateTimeFormatter.BASIC_ISO_DATE
                out = out.replace("{date:yyyyMMdd}", date.format(compact))
                out = out.replace("{date:yyyy-MM-dd}", date.toString())
            }
            if (gameId != null) {
                out = out.replace("{gameId}", gameId)
            }
            out
        }
}

/**
 * The mappings in one versioned JSON value in the sports prefs (`source_mappings.v1`), plus the last
 * fetch outcome per mapping. No Room schema changes (ADR-0076). Every add/change/remove is audited;
 * a corrupt value reads as no mappings rather than crashing or inventing data.
 */
class SportsSourceMappingStore(
    private val kv: Kv,
    private val audit: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    /** The vault host of a service id, for the Spor settings list; null when no vault is wired. */
    val hostOf: (String) -> String? = { null },
) {
    @Serializable
    private data class MappingFile(
        val schema: Int = 1,
        val mappings: List<SportsSourceMapping> = emptyList(),
        val fetch: Map<String, MappingFetchStatus> = emptyMap(),
    )

    @Synchronized
    fun list(): List<SportsSourceMapping> =
        read().mappings
            .mapNotNull { SportsSourceMappings.validate(it).getOrNull() }
            .sortedBy { it.id }

    @Synchronized
    fun get(id: String): SportsSourceMapping? = list().firstOrNull { it.id == id }

    @Synchronized
    fun fetchStatus(id: String): MappingFetchStatus? = read().fetch[id]

    @Synchronized
    fun put(mapping: SportsSourceMapping): Result<Unit> {
        val validated = SportsSourceMappings.validate(mapping)
        val clean = validated.getOrNull()
        val file = read()
        val existed = clean != null && file.mappings.any { it.id == clean.id }
        val tooMany = clean != null && !existed && file.mappings.size >= MAX_MAPPINGS
        return when {
            clean == null -> validated.map { }
            tooMany -> Result.failure(IllegalArgumentException("too many sports source mappings"))
            else -> {
                val next = file.mappings.filter { it.id != clean.id } + clean
                write(file.copy(mappings = next.sortedBy { it.id }))
                val action = if (existed) "change" else "add"
                audit(
                    "sports_source_mapping action=$action id=${token(clean.id)} " +
                        "service=${token(clean.serviceId)} sport=${token(clean.sport)} " +
                        "league=${token(clean.resolvedLeagueId)}",
                )
                Result.success(Unit)
            }
        }
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val file = read()
        val removed = file.mappings.any { it.id == id }
        if (removed) {
            val kept = file.mappings.filter { it.id != id }
            write(file.copy(mappings = kept, fetch = file.fetch - id))
            audit("sports_source_mapping action=remove id=${token(id)}")
        }
        return removed
    }

    @Synchronized
    fun recordFetch(
        id: String,
        status: String,
        count: Int,
    ) {
        val file = read()
        val cleaned = status.filter { it.isLetterOrDigit() || it == '_' }.take(MAX_STATUS_LENGTH)
        val cleanStatus = cleaned.ifBlank { "FAILED" }
        val entry = MappingFetchStatus(cleanStatus, count.coerceAtLeast(0), clock())
        write(file.copy(fetch = file.fetch + (id to entry)))
    }

    private fun read(): MappingFile {
        val decoded =
            kv.get(KEY)?.let { raw ->
                runCatching { SportsSourceMappings.json.decodeFromString<MappingFile>(raw) }.getOrNull()
            }
        return if (decoded != null && decoded.schema == SCHEMA) decoded else MappingFile()
    }

    private fun write(file: MappingFile) {
        kv.put(KEY, SportsSourceMappings.json.encodeToString(file))
    }

    private fun token(raw: String): String {
        return raw.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
    }

    companion object {
        const val KEY = "source_mappings.v1"
        const val SCHEMA = 1
        const val MAX_MAPPINGS = 32
        private const val MAX_STATUS_LENGTH = 32
    }
}
