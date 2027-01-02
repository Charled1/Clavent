package dev.clavent.sports

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * One day's games for the user: favourite team's first, then by start; leagues that could not be read.
 * When the daily request budget is spent, [games] are the last fetched ones and [staleAtMs] says
 * when they were fetched; the screen shows that instead of an error.
 */
data class Board(
    val games: List<Game>,
    val failed: List<League>,
    val budgetExhausted: Boolean = false,
    val staleAtMs: Long? = null,
    /** Leagues whose games are the last known ones; the others are up to date. */
    val stale: Set<String> = emptySet(),
)

/**
 * ADR-0046: what the area, the tools and the watcher read. Only switched-on sports; followed leagues plus each
 * favourite team's league. Answers are reused for 10 minutes, for 1 minute while a game in them is live.
 */
class SportsHub(
    private val source: SportsSource,
    val prefs: SportsPrefs,
    private val clock: () -> Long = System::currentTimeMillis,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Whether the keyed football source has its key; the screen and the tools answer honestly when it does not. */
    private val keyPresent: () -> Boolean = { true },
    /** Agent-managed vault mappings (ADR-0076); the store is the live source when one is wired. */
    val mappingStore: SportsSourceMappingStore? = null,
) {
    private data class Cached<T>(
        val at: Long,
        val ttl: Long,
        val value: T,
    )

    private val lock = Mutex()
    private val games = mutableMapOf<String, Cached<List<Game>>>()
    private val tables = mutableMapOf<String, Cached<Standings>>()
    private val teams = mutableMapOf<String, Cached<List<Team>>>()
    private val summaries = mutableMapOf<String, Cached<MatchSummary>>()

    /** Last successful games per league, kept past [clear] so an exhausted budget can serve them. */
    private val lastGood = mutableMapOf<String, Cached<List<Game>>>()

    /** League keys the manual refresh asked to refetch even while the budget is paused. */
    private val forced = mutableSetOf<String>()

    private val budgeted: BudgetedSportsSource? get() = source as? BudgetedSportsSource

    private fun remainingFor(league: League): Int? {
        val usage = budgeted?.usageFor(league)
        return usage?.let { SportsBudget.remainingRequests(it) }
    }

    private fun budgetPaused(league: League): Boolean = SportsBudget.paused(remainingFor(league))

    /**
     * How often live games may be polled right now: the remaining daily budget of the sources
     * serving them, spread over the rest of the match (at most until midnight). Null pauses
     * automatic polling (the reserve stays for the manual refresh); a source with no known
     * cap keeps [defaultMs].
     */
    fun liveIntervalMs(
        games: List<Game>,
        defaultMs: Long,
    ): Long? {
        val live = games.filter { it.state == GameState.LIVE }
        val source = budgeted
        val remaining =
            if (live.isEmpty() || source == null) {
                null
            } else {
                live.mapNotNull { g -> leagueById(g.leagueId)?.let { source.usageFor(it) } }
                    .mapNotNull { SportsBudget.remainingRequests(it) }
                    .minOrNull()
            }
        val horizonEnd =
            minOf(
                live.maxOfOrNull { it.start + SportsBudget.MATCH_MS } ?: 0L,
                today().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            )
        return if (remaining == null) {
            if (live.any { leagueById(it.leagueId)?.let(prefs::espnCode) != null }) prefs.refreshMinutes() * LIVE_TTL else defaultMs
        } else {
            SportsBudget.liveIntervalMs(remaining, horizonEnd - clock(), defaultMs)
        }
    }

    fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()

    /** True when the built-in football service has a user key (read from the vault at call time). */
    fun liveFootballKeyPresent(): Boolean = keyPresent()

    /** The agent-managed mappings currently stored (ADR-0076). */
    fun mappings(): List<SportsSourceMapping> = mappingStore?.list().orEmpty()

    fun mappingForLeague(leagueId: String): SportsSourceMapping? {
        return mappings().firstOrNull { it.resolvedLeagueId == leagueId }
    }

    /** Catalog leagues plus the custom leagues the mappings introduce. */
    fun catalogLeagues(): List<League> {
        val catalogIds = Leagues.ALL.map { it.id }.toSet()
        val custom = mappings().mapNotNull { it.toLeague() }.filter { it.id !in catalogIds }
        return Leagues.ALL + custom
    }

    fun leagueById(id: String?): League? = catalogLeagues().firstOrNull { it.id == id }

    fun leagueName(id: String): String = leagueById(id)?.name?.takeIf { it.isNotBlank() } ?: id

    /** True when a keyed or mapped source actually serves this sport right now. */
    fun vaultAvailable(league: League): Boolean = mappingForLeague(league.id) != null || (league.source == Source.LIVE_FOOTBALL && keyPresent())

    fun covers(league: League): Boolean =
        when (prefs.feed(league)) {
            "espn" -> true
            "vault" -> league.source == Source.LIVE_FOOTBALL || mappingForLeague(league.id) != null
            else -> false
        }

    fun sportCovered(sport: Sport): Boolean = catalogLeagues().any { it.sport == sport && covers(it) }

    fun hasMappedSource(): Boolean = mappings().isNotEmpty()

    /** Leagues of switched-on sports that a source actually covers (catalog football, or mapped). */
    fun visibleLeagues(): List<League> =
        catalogLeagues().filter { league ->
            prefs.enabled(league.sport) &&
                covers(league)
        }

    /**
     * Followed leagues of switched-on sports, with each favourite team's league.
     * Custom mapped leagues are on by default.
     */
    fun boardLeagues(): List<League> {
        val favs = favorites().map { it.leagueId } + prefs.watchedLeagues()
        val ids = prefs.followed() + favs
        return visibleLeagues().filter { league ->
            val mapping = mappingForLeague(league.id)
            league.id in ids || (mapping != null && mapping.leagueId == null)
        }
    }

    fun favorites(): List<FavTeam> = prefs.visibleSports().flatMap(prefs::teams)

    fun isFavorite(g: Game): Boolean = prefs.enabled(g.sport) && prefs.teams(g.sport).any { g.has(it.id) }

    suspend fun board(day: LocalDate = today()): Board = gamesOf(boardLeagues(), day)

    /** The day's games as last read, the followed teams first; asks no source, so a page may call it every minute. */
    suspend fun known(day: LocalDate = today()): List<Game> {
        val leagues = boardLeagues()
        val read = lock.withLock { leagues.associateWith { lastGood["${it.id}:$day:$day:${prefs.feedKey(it)}"] } }
        val old = read.filter { (_, c) -> c != null && clock() - c.at >= c.ttl }.keys.map { it.id }.toSet()
        return once(read.values.flatMap { it?.value.orEmpty() }, old).sortedWith(compareByDescending<Game> { isFavorite(it) }.thenBy { it.start })
    }

    /** Games of [leagues] on [day]; a league that cannot be read goes to [Board.failed]. */
    suspend fun gamesOf(
        leagues: List<League>,
        day: LocalDate,
        to: LocalDate = day,
    ): Board =
        coroutineScope {
            val results = leagues.map { l -> l to async { leagueGames(l, day, to) } }.map { (l, d) -> l to d.await() }
            val stale = results.filter { it.second.staleAtMs != null }.map { it.first.id }.toSet()
            val all = results.flatMap { it.second.result.getOrNull().orEmpty() }
            Board(
                games = once(all, stale).sortedWith(compareByDescending<Game> { isFavorite(it) }.thenBy { it.start }),
                failed = results.filter { it.second.result.isFailure }.map { it.first },
                budgetExhausted = results.any { it.second.exhausted },
                staleAtMs = results.mapNotNull { it.second.staleAtMs }.minOrNull(),
                stale = stale,
            )
        }

    /**
     * A league the agent added may carry the games a listed league brings too; such a game is kept once.
     * The copy the user follows (its team or the game itself) stays, then the up-to-date one, then the listed league's.
     */
    private fun once(
        games: List<Game>,
        stale: Set<String>,
    ): List<Game> {
        val (listed, added) = games.partition { Leagues.byId(it.leagueId) != null }
        if (listed.isEmpty() || added.isEmpty()) return games
        val watched = prefs.watches()
        val rank = compareBy<Game>({ !isFavorite(it) && it.id !in watched }, { it.leagueId in stale })
        val dropped = mutableSetOf<Game>()
        val disputed = mutableMapOf<Game, Pair<Int, Int>>()
        added.forEach { own ->
            val twin = listed.firstOrNull { it !in dropped && sameGame(it, own) } ?: return@forEach
            val (kept, left) = if (rank.compare(own, twin) < 0) own to twin else twin to own
            dropped += left
            if (left.leagueId !in stale) differing(kept, left)?.let { disputed[kept] = it }
        }
        return games.filter { it !in dropped }.map { g -> disputed[g]?.let { g.copy(otherScore = it) } ?: g }
    }

    /** What [other] says when both sources give a score for the same stage of the game and the two differ. */
    private fun differing(
        g: Game,
        other: Game,
    ): Pair<Int, Int>? {
        if (g.state != other.state || g.off != other.off) return null
        val mine = (g.home.score ?: return null) to (g.away.score ?: return null)
        val theirs = (other.home.score ?: return null) to (other.away.score ?: return null)
        return theirs.takeIf { it != mine }
    }

    /** A club plays one game at a time, so one club on the same side at the same hour is enough; sources spell names differently. */
    private fun sameGame(
        a: Game,
        b: Game,
    ): Boolean =
        a.sport == b.sport && abs(a.start - b.start) <= SAME_START_MS &&
            (SportsPrefs.clubKey(a.home.name) == SportsPrefs.clubKey(b.home.name) || SportsPrefs.clubKey(a.away.name) == SportsPrefs.clubKey(b.away.name))

    private data class LeagueGames(
        val result: Result<List<Game>>,
        /** When the served games were fetched, if they are kept past a spent budget. */
        val staleAtMs: Long? = null,
        val exhausted: Boolean = false,
    )

    private suspend fun leagueGames(
        l: League,
        from: LocalDate,
        to: LocalDate,
    ): LeagueGames {
        val key = "${l.id}:$from:$to:${prefs.feedKey(l)}"
        val fresh =
            lock.withLock {
                games[key]?.takeIf { clock() - it.at < it.ttl }
            }
        val manual = lock.withLock { forced.remove(key) }
        val paused = budgetPaused(l)
        val stale = lock.withLock { lastGood[key] }
        return when {
            fresh != null -> LeagueGames(Result.success(fresh.value))
            !manual && paused && stale != null -> LeagueGames(Result.success(stale.value), stale.at, exhausted = true)
            else -> fetchLeagueGames(l, from, to, paused, stale)
        }
    }

    private suspend fun fetchLeagueGames(
        l: League,
        from: LocalDate,
        to: LocalDate,
        paused: Boolean,
        stale: Cached<List<Game>>?,
    ): LeagueGames {
        val feed = prefs.feedKey(l)
        val key = "${l.id}:$from:$to:$feed"
        val reading = source.games(l, from, to)
        if (prefs.feedKey(l) == feed) prefs.recordFeed(l, reading.isFailure)
        return reading.fold(
            { list ->
                val ttl =
                    if (list.any { it.state == GameState.LIVE }) {
                        liveIntervalMs(list, LIVE_TTL) ?: SportsBudget.PAUSED_RECHECK_MS
                    } else {
                        TTL
                    }
                val at = clock()
                lock.withLock {
                    games[key] = Cached(at, ttl, list)
                    lastGood[key] = Cached(at, ttl, list)
                }
                prefs.reconcile(l, list.flatMap { listOf(it.home, it.away) }.map { it.teamId to it.name })
                LeagueGames(Result.success(list))
            },
            { error ->
                if (stale != null) {
                    LeagueGames(Result.success(stale.value), stale.at, exhausted = paused)
                } else {
                    LeagueGames(Result.failure(error), exhausted = paused)
                }
            },
        )
    }

    suspend fun season(
        l: League,
        teamId: String,
    ): Result<List<Game>> {
        val key = "season:${l.id}:${prefs.feedKey(l)}:$teamId"
        lock.withLock { games[key]?.takeIf { clock() - it.at < it.ttl }?.let { return Result.success(it.value) } }
        return source.season(l, teamId).onSuccess { list ->
            lock.withLock { games[key] = Cached(clock(), list.dayCacheTtl(), list) }
        }
    }

    /** Custom leagues can contribute ranks from the screen's cache without adding background requests. */
    suspend fun watchStandings(league: League): Standings? {
        if (Leagues.byId(league.id) != null) return standings(league).getOrNull()
        val key = league.id + prefs.feedKey(league)
        return lock.withLock { tables[key]?.takeIf { clock() - it.at < it.ttl }?.value }
    }

    suspend fun standings(l: League): Result<Standings> {
        val key = l.id + prefs.feedKey(l)
        val cached = lock.withLock { tables[key] }
        if (cached != null && clock() - cached.at < cached.ttl) return Result.success(cached.value)
        val reading =
            if (budgetPaused(l)) {
                Result.failure(IllegalStateException("daily request budget is paused for automatic reads"))
            } else {
                source.standings(l)
            }
        if (reading.isFailure && cached != null) return Result.success(cached.value.copy(staleAtMs = cached.at))
        return reading.onSuccess { t ->
            lock.withLock { tables[key] = Cached(clock(), TTL, t) }
            prefs.reconcile(l, t.rows.map { it.teamId to it.name })
        }
    }

    suspend fun teams(l: League): Result<List<Team>> {
        lock.withLock { teams[l.id + prefs.feedKey(l)]?.takeIf { clock() - it.at < it.ttl }?.let { return Result.success(it.value) } }
        return source.teams(l).onSuccess { t -> lock.withLock { teams[l.id + prefs.feedKey(l)] = Cached(clock(), TEAMS_TTL, t) } }
    }

    /** One summary serves all three match tabs. The vault source handles its own request gap. */
    suspend fun summary(g: Game): Result<MatchSummary?> {
        val l = leagueById(g.leagueId) ?: return Result.success(null)
        if (prefs.espnCode(l) == null) return source.summary(l, g.id)
        val key = "${l.id}:${prefs.feedKey(l)}:${g.id}"
        lock.withLock { summaries[key]?.takeIf { clock() - it.at < it.ttl }?.let { return Result.success(it.value) } }
        return source.summary(l, g.id).onSuccess { summary ->
            val ttl = if (g.state == GameState.LIVE) prefs.refreshMinutes() * LIVE_TTL else TTL
            if (summary != null) lock.withLock { summaries[key] = Cached(clock(), ttl, summary) }
        }
    }

    /**
     * The refresh button: the next read goes to the source (spending the manual reserve when
     * the budget is paused). Team lists and the last fetched games are kept (they change
     * seldom, and they are what an exhausted budget falls back to).
     */
    suspend fun clear() =
        lock.withLock {
            forced.addAll(games.keys)
            games.clear()
            tables.replaceAll { _, entry -> entry.copy(ttl = 0L) }
            summaries.clear()
        }

    /** Teams of switched-on sports whose name contains [query] (case and Turkish letters ignored). */
    suspend fun searchTeams(query: String): List<Team> {
        val q = fold(query)
        if (q.isBlank()) return emptyList()
        return coroutineScope { visibleLeagues().map { async { teams(it).getOrNull().orEmpty() } }.flatMap { it.await() } }
            .filter { fold(it.name).contains(q) || fold(it.abbr) == q }
    }

    companion object {
        const val TTL = 10 * 60_000L
        const val LIVE_TTL = 60_000L
        const val TEAMS_TTL = 24 * 60 * 60_000L
        private const val SAME_START_MS = 30 * 60_000L

        /** Lower case without accents; ı and İ become i so "fenerbahce" finds "Fenerbahçe". */
        fun fold(s: String): String =
            Normalizer.normalize(s.replace('ı', 'i').replace('İ', 'I'), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "").lowercase().trim()
    }
}
