package dev.clavent.sports

import dev.clavent.apivault.ApiErrorKind
import dev.clavent.apivault.ApiException
import dev.clavent.apivault.ApiExecutor
import dev.clavent.apivault.ApiVault
import dev.clavent.apivault.UsageSnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

internal fun List<Game>.dayCacheTtl(): Long = if (any { it.state == GameState.LIVE }) SportsHub.LIVE_TTL else SportsHub.TTL

/**
 * Where games, tables and teams come from (ADR-0046). Every call is a read; a failure says why.
 * No DefaultImpls: with two suspending defaults that return a Result the compiler writes a class R8 refuses.
 */
@JvmDefaultWithoutCompatibility
interface SportsSource {
    suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate = from,
    ): Result<List<Game>>

    suspend fun season(
        league: League,
        teamId: String,
    ): Result<List<Game>> = Result.failure(IllegalStateException("No season endpoint"))

    suspend fun standings(league: League): Result<Standings>

    suspend fun teams(league: League): Result<List<Team>>

    /** Statistics, events and line-ups of one game; sources without them return null. */
    suspend fun summary(
        league: League,
        gameId: String,
    ): Result<MatchSummary?> = Result.success(null)
}

/**
 * ADR-0067 §7: football from the user's own live-football-api key, through the vault executor (the
 * single exit point: the key is read from the vault by the executor at call time and never reaches
 * this class, a log line or a result message). One `/matches` response serves every league on that day and is
 * kept for [dayCacheTtl]; the coverage list is kept a week. Executor failures are reworded by kind
 * only, so provider text (and anything echoed in it) never propagates.
 */
class LiveFootballSource(
    private val api: ApiExecutor,
    private val vault: ApiVault,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : SportsSource, BudgetedSportsSource {
    private data class Cached<T>(
        val at: Long,
        val value: T,
    )

    private val lock = Mutex()
    private val summaries = linkedMapOf<String, Cached<LiveFootballParse.Details>>()
    private val matchesByDay = mutableMapOf<LocalDate, Cached<List<Game>>>()
    private var coverage: Cached<List<ProviderLeague>>? = null

    /** Why this league cannot be served right now, or null when it can. */
    private fun guard(league: League): Throwable? =
        when {
            league.source != Source.LIVE_FOOTBALL ->
                IllegalStateException("${league.sport.key} has no data source yet")
            !vault.keyPresent(SERVICE_ID) -> IllegalStateException(NO_KEY_MESSAGE)
            else -> null
        }

    /** Executor failures reworded by kind; the provider's own text is never copied into the message. */
    private fun failure(e: Throwable): Throwable =
        IllegalStateException(
            when ((e as? ApiException)?.kind) {
                ApiErrorKind.NO_KEY -> NO_KEY_MESSAGE
                ApiErrorKind.AUTH_FAILED -> AUTH_MESSAGE
                ApiErrorKind.RATE_LIMITED, ApiErrorKind.TOO_SOON -> RATE_MESSAGE
                ApiErrorKind.CREDITS_EXHAUSTED, ApiErrorKind.DAILY_LIMIT -> CREDITS_MESSAGE
                else -> UNAVAILABLE_MESSAGE
            },
        )

    private suspend fun call(
        endpoint: String,
        params: Map<String, String>,
    ): Result<String> =
        api.call(SERVICE_ID, endpoint, params).fold(
            { Result.success(it.body) },
            { Result.failure(failure(it)) },
        )

    override suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate,
    ): Result<List<Game>> {
        val blocked = guard(league)
        if (blocked != null) return Result.failure(blocked)
        val collected = mutableListOf<Game>()
        var failed: Throwable? = null
        for (date in datesByCloseness(from, to)) {
            if (failed != null) break
            matchesOf(date).fold({ day -> collected += day.filter { it.leagueId == league.id } }, { failed = it })
        }
        val sorted = collected.sortedBy { it.start }
        val firstFailure = failed
        return if (firstFailure != null && sorted.isEmpty()) Result.failure(firstFailure) else Result.success(sorted)
    }

    /** Nearest day first, so a rate-limited range still answers the days that matter most. */
    private fun datesByCloseness(
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate> {
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        return generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .sortedWith(compareBy<LocalDate> { abs(it.toEpochDay() - today.toEpochDay()) }.thenBy { it.toEpochDay() })
            .toList()
    }

    private suspend fun matchesOf(date: LocalDate): Result<List<Game>> =
        lock.withLock {
            val fresh = matchesByDay[date]?.takeIf { clock() - it.at < it.value.dayCacheTtl() }
            fresh?.let { return@withLock Result.success(it.value) }
            call("matches", mapOf("date" to date.toString(), "lang" to "en")).map { body ->
                LiveFootballParse.matches(body).also { games -> matchesByDay[date] = Cached(clock(), games) }
            }
        }

    override suspend fun standings(league: League): Result<Standings> {
        val blocked = guard(league)
        if (blocked != null) return Result.failure(blocked)
        val coverageList =
            lock.withLock {
                val fresh = coverage?.takeIf { clock() - it.at < COVERAGE_TTL }
                fresh?.let { return@withLock Result.success(it.value) }
                call("leagues", emptyMap()).map { body ->
                    LiveFootballParse.leagues(body).also { leagues -> coverage = Cached(clock(), leagues) }
                }
            }
        return coverageList.fold(
            { providers ->
                val providerId = LiveFootballLeagueMap.providerId(league, providers)
                if (providerId == null) {
                    val unmatched = "live-football-api has no league matching ${league.name} yet"
                    Result.failure(IllegalStateException(unmatched))
                } else {
                    call("league_standings", mapOf("league_id" to providerId)).map {
                        LiveFootballParse.standings(it, league)
                    }
                }
            },
            { Result.failure(it) },
        )
    }

    /** No teams endpoint in the built-in service: a league's teams are its table rows. */
    override suspend fun teams(league: League): Result<List<Team>> =
        standings(league).fold(
            { Result.success(it.rows.map { row -> Team(row.teamId, row.name, "", league.id) }) },
            { Result.success(emptyList()) },
        )

    override suspend fun summary(
        league: League,
        gameId: String,
    ): Result<MatchSummary?> {
        val rejected: Result<MatchSummary?>? =
            when {
                league.source != Source.LIVE_FOOTBALL || !GAME_ID.matches(gameId) -> Result.success(null)
                !vault.keyPresent(SERVICE_ID) -> Result.failure(IllegalStateException(NO_KEY_MESSAGE))
                else -> null
            }
        if (rejected != null) return rejected
        return lock.withLock {
            val previous = summaries[gameId]
            val age = previous?.let { clock() - it.at } ?: Long.MAX_VALUE
            val params = mapOf("match_id" to gameId)
            when {
                previous != null && age in 0 until SportsHub.LIVE_TTL ->
                    Result.success(previous.value.summary)
                previous != null && age in 0 until SportsHub.TTL && previous.value.summary.lineups.isEmpty() -> {
                    // The vault enforces a service-wide gap. Never spend the next slot on details again.
                    val response = call("lineups", params).getOrElse { return@withLock Result.success(previous.value.summary) }
                    val joined = previous.value.withLineups(response)
                    summaries[gameId] = Cached(clock(), previous.value.copy(summary = joined))
                    Result.success(joined)
                }
                else ->
                    call("live_match_details", params).map { details ->
                        val parsed = LiveFootballParse.details(details)
                        val known = previous?.value?.summary?.lineups.orEmpty().takeIf { age in 0 until SportsHub.TTL }.orEmpty()
                        val next = parsed.summary.copy(lineups = known)
                        summaries[gameId] = Cached(clock(), parsed.copy(summary = next))
                        if (summaries.size > MAX_SUMMARIES) summaries.remove(summaries.keys.first())
                        next
                    }
            }
        }
    }

    /** The vault's counters for this service: the hub paces live polling by what is left today. */
    override fun usageFor(league: League): UsageSnapshot? = if (league.source == Source.LIVE_FOOTBALL) vault.usage(SERVICE_ID) else null

    companion object {
        private const val MAX_SUMMARIES = 6
        const val SERVICE_ID = "live-football-api"
        private const val NO_KEY_MESSAGE =
            "live-football-api key is not set; ask for it with key_ask, place service.live-football-api"
        private const val AUTH_MESSAGE =
            "live-football-api key was rejected; ask for a new one with key_ask, place service.live-football-api, again true"
        private const val RATE_MESSAGE = "live-football-api is rate limited right now; try again later"
        private const val CREDITS_MESSAGE =
            "live-football-api credits or the daily limit are exhausted; the user can check in Settings (API keys)"
        private const val UNAVAILABLE_MESSAGE = "live-football-api could not be read right now"
        private const val COVERAGE_TTL = 7L * 24 * 60 * 60 * 1000
        private val GAME_ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}

/** A league of a sport no keyed source covers: an honest failure, never invented data. */
object UnsupportedSource : SportsSource {
    private fun <T> failure(league: League): Result<T> {
        val message = "${league.sport.key} has no data source yet"
        return Result.failure(IllegalStateException(message))
    }

    override suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate,
    ): Result<List<Game>> = failure(league)

    override suspend fun standings(league: League): Result<Standings> = failure(league)

    override suspend fun teams(league: League): Result<List<Team>> = failure(league)
}

/**
 * Routes each league to its source (ADR-0076): a vault-mapped source wins for its sport/league,
 * live-football-api stays the default for football, and anything else is honestly unsupported.
 * Mapped instances are cached by mapping content, so a changed mapping replaces its source (and its
 * cache) while an unchanged one keeps answering from cache.
 */
class SourceRouter(
    private val football: SportsSource? = null,
    private val personalSource: ((League) -> SportsSource?)? = null,
    private val mappedProvider: () -> List<VaultMappedSource> = { emptyList() },
) : SportsSource, BudgetedSportsSource {
    private val mappedCache = mutableMapOf<String, VaultMappedSource>()

    @Synchronized
    private fun mappedFor(league: League): VaultMappedSource? {
        val provided = mappedProvider()
        val freshKeys = provided.map { it.cacheKey }.toSet()
        mappedCache.keys.retainAll(freshKeys)
        provided.forEach { candidate ->
            val existing = mappedCache[candidate.cacheKey]
            if (existing == null) mappedCache[candidate.cacheKey] = candidate
        }
        return mappedCache.values.firstOrNull { it.handles(league) }
    }

    private fun of(league: League): SportsSource =
        personalSource?.invoke(league) ?: mappedFor(league)
            ?: if (league.source == Source.LIVE_FOOTBALL) {
                football ?: UnsupportedSource
            } else {
                UnsupportedSource
            }

    override suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate,
    ) = of(league).games(league, from, to)

    override suspend fun season(
        league: League,
        teamId: String,
    ) = of(league).season(league, teamId)

    override suspend fun standings(league: League) = of(league).standings(league)

    override suspend fun teams(league: League) = of(league).teams(league)

    override suspend fun summary(
        league: League,
        gameId: String,
    ) = of(league).summary(league, gameId)

    /** The mapped source wins for its league; its vault counters pace the hub's live polling. */
    override fun usageFor(league: League): UsageSnapshot? {
        val routed = of(league) as? BudgetedSportsSource
        return routed?.usageFor(league)
    }
}
