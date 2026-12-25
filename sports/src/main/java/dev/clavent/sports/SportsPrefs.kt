package dev.clavent.sports

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Kv lives in :mcp (dev.clavent.sports package, G2/A1); same package, no import needed.

class MemoryKv : Kv {
    private val map = mutableMapOf<String, String>()

    override fun get(key: String) = map[key]

    override fun put(
        key: String,
        value: String?,
    ) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

class SharedKv(
    context: Context,
) : Kv {
    private val prefs = context.getSharedPreferences("sports", Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(
        key: String,
        value: String?,
    ) = prefs.edit().putString(key, value).apply()
}

/** The user's team in one sport. */
@Serializable
data class FavTeam(
    val id: String,
    val name: String,
    val leagueId: String,
)

/** Alerts for followed games other than the favourite team's: off, the sport's default moments, or every score. */
enum class NotifyLevel { OFF, DEFAULT, EVERY }

enum class Moment { GOAL, RED, HALF, FINAL }

/** ADR-0046: which sports show, followed leagues, the team per sport, alert level, the lock screen card. */
class SportsPrefs(
    private val kv: Kv,
    val personal: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onFeedNotice: (League, Boolean) -> Unit = { _, _ -> },
) {
    fun rules(leagueId: String): LeagueRules? = kv.get("rules_$leagueId")?.let { runCatching { Json.decodeFromString<LeagueRules>(it) }.getOrNull() }?.takeIf { it.valid() }

    fun setRules(
        leagueId: String,
        rules: LeagueRules?,
    ) {
        require(rules == null || rules.valid())
        kv.put("rules_$leagueId", rules?.let { Json.encodeToString(it) })
        changed()
    }

    fun feed(league: League): String {
        if (!personal || league.id.startsWith("custom.")) return "vault"
        val default = if (league.sport == Sport.FOOTBALL || league.id == "nba") "espn" else "off"
        return kv.get("feed_${league.id}")?.substringBefore('|') ?: default
    }

    fun espnCode(league: League): String? = if (feed(league) == "espn") kv.get("feed_${league.id}")?.substringAfter('|') ?: league.id else null

    fun refreshMinutes(): Int = kv.get("feed_interval")?.toIntOrNull()?.takeIf { it in 1..30 } ?: 2

    fun feedKey(league: League): String = if (personal) "${feed(league)}:${espnCode(league)}:${refreshMinutes()}" else ""

    @Synchronized
    fun setFeed(
        league: League,
        provider: String,
        code: String,
        minutes: Int,
    ): Boolean {
        if (!personal || minutes !in 1..30 || provider !in listOf("espn", "vault", "off")) return false
        if (provider == "espn" && (league.sport == Sport.VOLLEYBALL || !validCode(code))) return false
        val key = "feed_${league.id}"
        val old = kv.get(key).orEmpty()
        val value = "$provider|" + if (provider == "espn") code else ""
        if (value == old && minutes == refreshMinutes()) return true
        kv.put("feed_undo", "${league.id};${refreshMinutes()};$old")
        kv.put(key, value)
        kv.put("feed_interval", minutes.toString())
        kv.put("feed_failed_${league.id}", null)
        changed()
        onFeedNotice(league, false)
        return true
    }

    fun canUndoFeed() = personal && kv.get("feed_undo") != null

    @Synchronized
    fun undoFeed(): Boolean {
        if (!personal) return false
        val parts = kv.get("feed_undo")?.split(';', limit = 3)?.takeIf { it.size == 3 } ?: return false
        val league = Leagues.byId(parts[0]) ?: return false
        kv.put("feed_${league.id}", parts[2].ifBlank { null })
        kv.put("feed_interval", parts[1])
        kv.put("feed_undo", null)
        kv.put("feed_failed_${league.id}", null)
        changed()
        onFeedNotice(league, false)
        return true
    }

    @Synchronized
    internal fun recordFeed(
        league: League,
        failed: Boolean,
    ) {
        if (!personal) return
        val key = "feed_failed_${league.id}"
        val old = kv.get(key)
        if (!failed) {
            if (old != null) kv.put(key, null)
            return
        }
        val now = clock()
        val since = old?.substringBefore(';')?.toLongOrNull()?.takeIf { it <= now } ?: now
        val count = (old?.substringAfter(';')?.toIntOrNull() ?: 0) + 1
        kv.put(key, "$since;$count")
        // A phone without a connection is no news: hours of failures are, and one notice a day covers every league.
        val said = kv.get(NOTICE)?.toLongOrNull() ?: 0
        if (count < FAILURES || now - since < FAILING_MS || now - said in 0 until NOTICE_MS) return
        kv.put(NOTICE, now.toString())
        onFeedNotice(league, true)
    }

    /**
     * Another source numbers the clubs its own way: a followed team is found again by its name, and takes the number the
     * current source uses. [seen] is id to name as just read.
     */
    @Synchronized
    internal fun reconcile(
        league: League,
        seen: List<Pair<String, String>>,
    ) {
        val s = league.sport
        val mine = teams(s)
        val next =
            mine.map { t ->
                if (t.leagueId != league.id) return@map t
                val ids = seen.filter { clubKey(it.second) == clubKey(t.name) }.map { it.first }.distinct()
                if (ids.size == 1 && ids[0] != t.id) t.copy(id = ids[0]) else t
            }
        if (next == mine) return
        kv.put("teams_${s.key}", Json.encodeToString(next.drop(1)))
        setFavorite(s, next.first())
    }

    fun failedFeeds() = Leagues.ALL.filter { kv.get("feed_failed_${it.id}") != null }.map { it.id }

    companion object {
        private val CODE = Regex("[a-z0-9]+([.-][a-z0-9]+)*")
        private const val NOTICE = "feed_notice_at"
        private const val FAILURES = 3
        private const val FAILING_MS = 2 * 3_600_000L
        private const val NOTICE_MS = 24 * 3_600_000L
        private val CLUB_WORDS = setOf("sk", "fk", "jk", "fc", "afc", "cf", "sc", "ac", "as", "spor", "kulubu", "club")

        /** "Galatasaray SK" and "Galatasaray" are one club; the letters' accents do not matter either. */
        internal fun clubKey(name: String): String {
            val words = SportsHub.fold(name).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
            return words.filter { it !in CLUB_WORDS }.ifEmpty { words }.joinToString(" ")
        }

        fun validCode(code: String) = code.length <= 48 && CODE.matches(code)
    }

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private fun changed() {
        _version.value++
    }

    fun enabled(s: Sport): Boolean = kv.get("on_${s.key}")?.toBooleanStrictOrNull() ?: (s == Sport.FOOTBALL)

    fun setEnabled(
        s: Sport,
        on: Boolean,
    ) {
        kv.put("on_${s.key}", on.toString())
        changed()
    }

    /** Followed leagues of every sport. Each sport keeps its own choice; before slice 2 one list held football's. */
    fun followed(): Set<String> = Sport.entries.flatMap { followedOf(it) }.toSet()

    private fun followedOf(s: Sport): Set<String> {
        val ids = Leagues.of(s).map { it.id }.toSet()
        val stored = kv.get("followed_${s.key}") ?: kv.get("followed").takeIf { s == Sport.FOOTBALL }
        return stored?.split(',')?.filter { it in ids }?.toSet() ?: (Leagues.DEFAULT_FOLLOWED intersect ids)
    }

    fun setFollowed(
        leagueId: String,
        on: Boolean,
    ) {
        val s = Leagues.byId(leagueId)?.sport ?: return
        val now = followedOf(s).let { if (on) it + leagueId else it - leagueId }
        kv.put("followed_${s.key}", now.sorted().joinToString(","))
        changed()
    }

    fun favorite(s: Sport): FavTeam? = kv.get("fav_${s.key}")?.split('|', limit = 3)?.takeIf { it.size == 3 && it[0].isNotEmpty() }?.let { FavTeam(it[0], it[2], it[1]) }

    fun setFavorite(
        s: Sport,
        team: FavTeam?,
    ) {
        kv.put("fav_${s.key}", team?.let { "${it.id}|${it.leagueId}|${it.name}" })
        changed()
    }

    fun teams(s: Sport): List<FavTeam> {
        val more =
            kv.get("teams_${s.key}")?.let { raw ->
                runCatching { Json.decodeFromString<List<FavTeam>>(raw) }.getOrNull()
            }.orEmpty()
        return (listOfNotNull(favorite(s)) + more).distinctBy { it.leagueId to it.id }
    }

    fun followTeam(
        s: Sport,
        team: FavTeam,
        on: Boolean,
    ) {
        val rest = teams(s).filterNot { it.id == team.id && it.leagueId == team.leagueId }
        val next = if (on) (teams(s) + team).distinctBy { it.leagueId to it.id } else rest
        kv.put("teams_${s.key}", Json.encodeToString(next.drop(1)))
        setFavorite(s, next.firstOrNull())
    }

    fun moments(gameId: String): Set<Moment> {
        if (gameId !in watches()) return emptySet()
        val raw = kv.get("moments_$gameId") ?: return setOf(Moment.FINAL)
        return Moment.entries.filter { it.name in raw.split(',') }.toSet()
    }

    fun watchedLeagues() = watches().mapNotNull { kv.get("watch_league_$it") }

    fun watchMoments(
        gameId: String,
        selected: Set<Moment>,
        leagueId: String,
    ) {
        kv.put("moments_$gameId", selected.joinToString(",") { it.name })
        kv.put("watch_league_$gameId", leagueId)
        setWatch(gameId, selected.isNotEmpty())
    }

    fun notify(s: Sport): NotifyLevel =
        kv.get("notify_${s.key}")?.let { v ->
            NotifyLevel.entries.firstOrNull {
                it.name == v
            }
        } ?: NotifyLevel.DEFAULT

    fun setNotify(
        s: Sport,
        level: NotifyLevel,
    ) {
        kv.put("notify_${s.key}", level.name)
        changed()
    }

    fun lockCard(): Boolean = kv.get("lock")?.toBooleanStrictOrNull() ?: true

    fun setLockCard(on: Boolean) {
        kv.put("lock", on.toString())
        changed()
    }

    /** One-off "tell me when this game ends" watches, by game id (sports_watch). */
    fun watches(): Set<String> = kv.get("watch")?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty()

    fun setWatch(
        gameId: String,
        on: Boolean,
    ) {
        if (!on) {
            kv.put("moments_$gameId", null)
            kv.put("watch_league_$gameId", null)
        }
        val now = watches().let { if (on) it + gameId else it - gameId }
        kv.put("watch", now.sorted().joinToString(",").ifEmpty { null })
        changed()
    }

    /** Sports that have a source and are switched on. */
    fun visibleSports(): List<Sport> = Leagues.sports().filter(::enabled)
}
