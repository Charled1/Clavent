package dev.clavent.sports

import dev.clavent.apivault.ApiErrorKind
import dev.clavent.apivault.ApiException
import dev.clavent.apivault.ApiExecutor
import dev.clavent.apivault.ApiVault
import dev.clavent.apivault.UsageSnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs

/**
 * ADR-0076: a sports source built from one agent-managed mapping. Every fetch goes through the vault
 * executor (daily caps and minimum intervals apply), answers are cached like [LiveFootballSource],
 * and any failure degrades to a clear error — never fake data. Provider text never enters a message.
 */
class VaultMappedSource(
    val mapping: SportsSourceMapping,
    private val api: ApiExecutor,
    private val onFetch: (status: String, count: Int) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** The vault counters for this mapping's service; null keeps the old fixed cadence. */
    private val vault: ApiVault? = null,
) : SportsSource, BudgetedSportsSource {
    /** Stable identity for the router's instance cache: the mapping content itself. */
    val cacheKey: String = mapping.id + ":" + SportsSourceMappings.encode(mapping)

    private data class Cached<T>(
        val at: Long,
        val value: T,
    )

    private val lock = Mutex()
    private val gamesByDay = mutableMapOf<LocalDate, Cached<List<Game>>>()
    private var standingsCache: Cached<Standings>? = null
    private var teamsCache: Cached<List<Team>>? = null

    fun handles(league: League): Boolean = league.id == mapping.resolvedLeagueId

    /** The mapped service's vault counters; the hub paces live polling by what is left today. */
    override fun usageFor(league: League): UsageSnapshot? {
        val counters = vault
        return if (handles(league)) counters?.usage(mapping.serviceId) else null
    }

    private fun failure(message: String): Throwable = IllegalStateException(message)

    private fun guard(league: League): Throwable? =
        when {
            !handles(league) -> failure("${mapping.serviceId} is not mapped to ${league.id}")
            mapping.sportEnum == null -> failure("${mapping.serviceId} has an invalid sport mapping")
            else -> null
        }

    private suspend fun call(
        binding: CapabilityBinding,
        date: LocalDate? = null,
        gameId: String? = null,
    ): Result<JsonElement> {
        val params = SportsMappingParams.render(binding, date, gameId)
        return api.call(mapping.serviceId, binding.endpoint, params).fold(
            { response ->
                runCatching { Json.parseToJsonElement(response.body) }
                    .fold({ Result.success(it) }, { Result.failure(mappedFailure(mapping, onFetch, it)) })
            },
            { Result.failure(mappedFailure(mapping, onFetch, it)) },
        )
    }

    override suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate,
    ): Result<List<Game>> {
        val binding = mapping.games
        val blocked = guard(league)
        return when {
            blocked != null -> Result.failure(blocked)
            binding == null -> Result.failure(failure("${mapping.serviceId} has no games mapping"))
            else -> {
                val collected = mutableListOf<Game>()
                var failed: Throwable? = null
                for (date in MappedGameParser.datesByCloseness(from, to, clock(), zone)) {
                    if (failed != null) break
                    gamesOf(date, binding).fold({ day -> collected += day }, { failed = it })
                }
                val sorted = collected.sortedBy { it.start }
                val firstFailure = failed
                if (firstFailure != null && sorted.isEmpty()) {
                    Result.failure(firstFailure)
                } else {
                    Result.success(sorted)
                }
            }
        }
    }

    private suspend fun gamesOf(
        date: LocalDate,
        binding: CapabilityBinding,
    ): Result<List<Game>> =
        lock.withLock {
            val fresh = gamesByDay[date]?.takeIf { clock() - it.at < it.value.dayCacheTtl() }
            if (fresh != null) {
                Result.success(fresh.value)
            } else {
                call(binding, date = date).mapCatching { root ->
                    MappedGameParser.parseGames(mapping, zone, root, binding, date)
                }.onSuccess { games ->
                    gamesByDay[date] = Cached(clock(), games)
                    onFetch("OK", games.size)
                }
            }
        }

    override suspend fun standings(league: League): Result<Standings> {
        val binding = mapping.standings
        val blocked = guard(league)
        return when {
            blocked != null -> Result.failure(blocked)
            binding == null ->
                Result.failure(failure("${mapping.serviceId} has no standings mapping"))
            else -> {
                val fresh =
                    lock.withLock {
                        standingsCache?.takeIf { clock() - it.at < SportsHub.TTL }
                    }
                if (fresh != null) {
                    Result.success(fresh.value)
                } else {
                    call(binding).mapCatching { root ->
                        MappedTableParser.parseStandings(mapping, root, binding).also { table ->
                            standingsCache = Cached(clock(), table)
                            onFetch("OK", table.rows.size)
                        }
                    }
                }
            }
        }
    }

    override suspend fun teams(league: League): Result<List<Team>> {
        val binding = mapping.teams
        val blocked = guard(league)
        return when {
            blocked != null -> Result.failure(blocked)
            binding == null ->
                standings(league).map { it.rows.map { row -> Team(row.teamId, row.name, "", league.id) } }
            else -> {
                val fresh =
                    lock.withLock {
                        teamsCache?.takeIf { clock() - it.at < SportsHub.TEAMS_TTL }
                    }
                if (fresh != null) {
                    Result.success(fresh.value)
                } else {
                    call(binding).mapCatching { root ->
                        MappedTableParser.parseTeams(mapping, root, binding).also { teams ->
                            teamsCache = Cached(clock(), teams)
                            onFetch("OK", teams.size)
                        }
                    }
                }
            }
        }
    }

    override suspend fun summary(
        league: League,
        gameId: String,
    ): Result<MatchSummary?> {
        val binding = mapping.summary
        val usable = handles(league) && MappedTableParser.isUsableGameId(gameId)
        return when {
            binding == null || !usable -> Result.success(null)
            else ->
                call(binding, gameId = gameId).mapCatching { root ->
                    MappedTableParser.parseSummary(mapping, root, binding).also { summary ->
                        onFetch("OK", summary.stats.size)
                    }
                }
        }
    }
}

/** Games parsing for [VaultMappedSource]: field-map application, state lists and start-time parsing. */
object MappedGameParser {
    private const val EPOCH_MS_MIN = 100_000_000_000L
    private const val EPOCH_S_MIN = 1_000_000_000L
    private const val MS_PER_SECOND = 1000L
    private val LIVE_WORDS = setOf("in", "live", "inplay", "in_play", "progress", "playing")
    private val FINAL_WORDS = setOf("post", "final", "finished", "ended", "complete", "completed")

    fun datesByCloseness(
        from: LocalDate,
        to: LocalDate,
        nowMs: Long,
        zone: ZoneId,
    ): List<LocalDate> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .sortedWith(
                compareBy<LocalDate> { abs(it.toEpochDay() - today.toEpochDay()) }
                    .thenBy { it.toEpochDay() },
            ).toList()
    }

    fun parseGames(
        mapping: SportsSourceMapping,
        zone: ZoneId,
        root: JsonElement,
        binding: CapabilityBinding,
        date: LocalDate,
    ): List<Game> {
        val items =
            SportsJsonPaths.items(root, binding.items)
                ?: error("${mapping.serviceId} games items path was not found in the response")
        return items.mapNotNull { item -> runCatching { game(mapping, zone, item, binding, date) }.getOrNull() }
    }

    private fun game(
        mapping: SportsSourceMapping,
        zone: ZoneId,
        item: JsonElement,
        binding: CapabilityBinding,
        date: LocalDate,
    ): Game? {
        fun field(name: String): String? = binding.fields[name]?.let { SportsJsonPaths.scalar(item, it) }
        val required = listOf(field("id"), field("home.name"), field("away.name"))
        val parts = required.takeIf { values -> values.all { !it.isNullOrBlank() } } ?: return null
        val (id, homeName, awayName) = parts
        // The user's own word list wins; only a word it does not know can mean a game that is not played.
        val off = field("state")?.takeIf { word -> binding.stateValues.values.none { l -> l.any { it.trim().equals(word.trim(), true) } } }?.let(Off::of)
        val state = if (off != null) GameState.POST else stateOf(field("state"), binding)

        fun side(
            prefix: String,
            name: String,
        ): Side {
            val rawScore = binding.fields["$prefix.score"]?.let { SportsJsonPaths.intAt(item, it) }
            return Side(
                teamId = field("$prefix.teamId")?.takeIf { it.isNotBlank() } ?: name,
                name = name,
                abbr = field("$prefix.abbr").orEmpty(),
                score = if (state == GameState.PRE || (off != null && off != Off.SUSPENDED)) null else rawScore,
            )
        }
        val period = binding.fields["period"]?.let { SportsJsonPaths.intAt(item, it) } ?: 0
        return Game(
            id = id.orEmpty(),
            leagueId = mapping.resolvedLeagueId,
            sport = mapping.sportEnum ?: Sport.FOOTBALL,
            start = parseStart(field("start"), date, zone),
            state = state,
            clock = if (state == GameState.PRE) "" else field("clock").orEmpty(),
            home = side("home", homeName.orEmpty()),
            away = side("away", awayName.orEmpty()),
            period = period,
            tv = field("tv"),
            off = off,
        )
    }

    private fun stateOf(
        raw: String?,
        binding: CapabilityBinding,
    ): GameState {
        val value = raw?.trim()?.lowercase().orEmpty()
        if (value.isEmpty()) return GameState.PRE
        val lists = binding.stateValues

        fun matches(key: String): Boolean = lists[key].orEmpty().any { it.trim().lowercase() == value }
        return when {
            matches("live") -> GameState.LIVE
            matches("final") -> GameState.POST
            matches("scheduled") -> GameState.PRE
            value in LIVE_WORDS -> GameState.LIVE
            value in FINAL_WORDS -> GameState.POST
            else -> GameState.PRE
        }
    }

    private fun parseStart(
        raw: String?,
        date: LocalDate,
        zone: ZoneId,
    ): Long {
        val text = raw?.trim().orEmpty()
        val midnight = LocalDateTime.of(date, LocalTime.MIDNIGHT).atZone(zone).toInstant().toEpochMilli()
        val numeric = text.toLongOrNull()
        val fromNumeric =
            numeric?.let { value ->
                when {
                    abs(value) >= EPOCH_MS_MIN -> value
                    abs(value) >= EPOCH_S_MIN -> value * MS_PER_SECOND
                    else -> null
                }
            }
        return fromNumeric
            ?: runCatching { Instant.parse(text) }.getOrNull()?.toEpochMilli()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()?.toEpochMilli()
            ?: runCatching { LocalDateTime.parse(text.replace(' ', 'T')).atZone(zone) }
                .getOrNull()?.toInstant()?.toEpochMilli()
            ?: runCatching { LocalDate.parse(text).atStartOfDay(zone) }.getOrNull()?.toInstant()?.toEpochMilli()
            ?: runCatching { LocalDateTime.of(date, LocalTime.parse(text)).atZone(zone) }
                .getOrNull()?.toInstant()?.toEpochMilli()
            ?: midnight
    }
}

/** Standings/teams/summary parsing for [VaultMappedSource]. */
object MappedTableParser {
    private const val MAX_TEAMS = 512
    private const val MAX_STATS = 64
    private const val MAX_GAME_ID = 128

    fun parseStandings(
        mapping: SportsSourceMapping,
        root: JsonElement,
        binding: CapabilityBinding,
    ): Standings {
        val items =
            SportsJsonPaths.items(root, binding.items)
                ?: error("${mapping.serviceId} standings items path was not found in the response")
        val rows =
            if (binding.rows != null) {
                groupedRows(binding, items)
            } else {
                flatRows(binding, items)
            }
        return Standings(mapping.resolvedLeagueId, rows)
    }

    private fun groupedRows(
        binding: CapabilityBinding,
        groups: List<JsonElement>,
    ): List<StandingRow> {
        val rowsPath = binding.rows.orEmpty()
        return groups.flatMap { groupElement ->
            val groupName = binding.group?.let { SportsJsonPaths.scalar(groupElement, it) }
            val items = SportsJsonPaths.items(groupElement, rowsPath) ?: emptyList()
            items.mapNotNull { standingRow(binding, it, groupName) }.sortedBy { it.rank }
        }
    }

    private fun flatRows(
        binding: CapabilityBinding,
        items: List<JsonElement>,
    ): List<StandingRow> =
        items.mapNotNull { item ->
            val group = binding.fields["group"]?.let { SportsJsonPaths.scalar(item, it) }
            standingRow(binding, item, group)
        }.sortedBy { it.rank }

    private fun standingRow(
        binding: CapabilityBinding,
        item: JsonElement,
        group: String?,
    ): StandingRow? {
        fun field(name: String): String? = binding.fields[name]?.let { SportsJsonPaths.scalar(item, it) }

        fun intField(name: String): Int? = binding.fields[name]?.let { SportsJsonPaths.intAt(item, it) }
        val name = field("name")
        val rank = intField("rank")
        if (name.isNullOrBlank() || rank == null) return null
        val diffNumber = intField("diff")
        val diff =
            when {
                diffNumber == null -> field("diff").orEmpty()
                diffNumber > 0 -> "+$diffNumber"
                else -> "$diffNumber"
            }
        return StandingRow(
            rank = rank,
            teamId = field("teamId")?.takeIf { it.isNotBlank() } ?: name,
            name = name,
            played = intField("played") ?: 0,
            points = field("points").orEmpty(),
            diff = diff,
            note = field("note"),
            group = group,
        )
    }

    fun parseTeams(
        mapping: SportsSourceMapping,
        root: JsonElement,
        binding: CapabilityBinding,
    ): List<Team> {
        val items =
            SportsJsonPaths.items(root, binding.items)
                ?: error("${mapping.serviceId} teams items path was not found in the response")
        return items.mapNotNull { item ->
            fun field(name: String): String? = binding.fields[name]?.let { SportsJsonPaths.scalar(item, it) }
            val name = field("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val id = field("id")?.takeIf { it.isNotBlank() } ?: name
            Team(id, name, field("abbr").orEmpty(), mapping.resolvedLeagueId)
        }.take(MAX_TEAMS)
    }

    fun parseSummary(
        mapping: SportsSourceMapping,
        root: JsonElement,
        binding: CapabilityBinding,
    ): MatchSummary {
        val items =
            SportsJsonPaths.items(root, binding.items)
                ?: error("${mapping.serviceId} summary items path was not found in the response")
        val stats =
            items.mapNotNull { item ->
                fun field(name: String): String? = binding.fields[name]?.let { SportsJsonPaths.scalar(item, it) }
                val label = field("label")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val home = field("home") ?: return@mapNotNull null
                val away = field("away") ?: return@mapNotNull null
                StatLine(label, home, away)
            }.take(MAX_STATS)
        return MatchSummary(stats = stats)
    }

    fun isUsableGameId(gameId: String): Boolean {
        val badChar = { ch: Char -> ch.isISOControl() || ch.isWhitespace() || ch == '/' || ch == '\\' }
        return gameId.isNotEmpty() && gameId.length <= MAX_GAME_ID && gameId.none(badChar)
    }
}

/** Executor failures for a mapped source, reworded by kind; the fetch is reported either way. */
private fun mappedFailure(
    mapping: SportsSourceMapping,
    onFetch: (status: String, count: Int) -> Unit,
    e: Throwable,
): Throwable {
    val kind = (e as? ApiException)?.kind
    val message =
        when (kind) {
            ApiErrorKind.NO_KEY ->
                "${mapping.serviceId} key is not set; ask for it with key_ask, place service.${mapping.serviceId}"
            ApiErrorKind.AUTH_FAILED ->
                "${mapping.serviceId} rejected the key; ask for a new one with key_ask, place service.${mapping.serviceId}, again true"
            ApiErrorKind.RATE_LIMITED, ApiErrorKind.TOO_SOON ->
                "${mapping.serviceId} is rate limited right now; try again later"
            ApiErrorKind.CREDITS_EXHAUSTED, ApiErrorKind.DAILY_LIMIT ->
                "${mapping.serviceId} credits or the daily limit are exhausted; " +
                    "the user can check in Settings (API keys)"
            else -> "${mapping.serviceId} could not be read right now"
        }
    onFetch(kind?.name ?: "FAILED", 0)
    return IllegalStateException(message)
}
