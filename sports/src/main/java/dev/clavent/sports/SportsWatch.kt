package dev.clavent.sports

import kotlin.math.abs

enum class AlertKind {
    SOON,
    GOAL,
    GOAL_FOR,
    GOAL_AGAINST,
    RED_CARD,
    HALF_TIME,
    FULL_TIME,

    /** Postponed, cancelled or stopped. */
    OFF,
    RANK,
    QUARTER_END,
    CLOSE_FINISH,
    OVERTIME,
    SET_END,
    TIE_BREAK,
}

/** One thing to tell the user. [team] alerts are about the favourite team and also become a proactive card. */
data class Alert(
    val key: String,
    val kind: AlertKind,
    val sport: Sport,
    val team: Boolean,
    val game: Game? = null,
    val event: GameEvent? = null,
    /** Old and new rank for [AlertKind.RANK]. */
    val rank: Pair<Int, Int>? = null,
    val teamName: String? = null,
    /** The period that ended ([AlertKind.QUARTER_END]) or began ([AlertKind.OVERTIME]). */
    val period: Int? = null,
    val updateOnly: Boolean = false,
)

/**
 * ADR-0046: turns successive readings into alerts. Switched-off sports say nothing. The favourite team (alerts not off):
 * 30 minutes before, goals for and against, red cards, full time, a change of rank. A watched game: full time, then it
 * is forgotten. Every other followed game only at [NotifyLevel.EVERY]: goals, red cards, full time. The first reading
 * of a game only remembers it, so a restart does not repeat old goals.
 */
class SportsWatch(
    private val prefs: SportsPrefs,
    private val kv: Kv,
    private val clock: () -> Long = System::currentTimeMillis,
    private val table: (Sport) -> Standings?,
) {
    private val last = mutableMapOf<String, Game>()
    private val pendingGoals = mutableSetOf<String>()
    private val endedSaid = mutableMapOf<String, Int>()
    private val closeSaid = mutableSetOf<String>()

    @Synchronized
    fun step(games: List<Game>): List<Alert> {
        val out = mutableListOf<Alert>()
        val sent = sent()
        for (g in games) {
            if (!prefs.enabled(g.sport)) continue
            val prev = last.put("${g.leagueId}:${g.id}", g)
            val level = prefs.notify(g.sport)
            val fav = prefs.teams(g.sport).firstOrNull { g.has(it.id) && level != NotifyLevel.OFF }
            val selected = prefs.moments(g.id)
            val watched = selected.isNotEmpty()
            val every = level == NotifyLevel.EVERY
            val soonKey = "soon:${g.id}"
            if (fav != null && g.state == GameState.PRE && g.start - clock() in 0..SOON && soonKey !in sent) {
                out += Alert(soonKey, AlertKind.SOON, g.sport, true, g, teamName = fav.name)
            }
            if (g.sport != Sport.FOOTBALL) out += periods(g, prev, fav, every)
            if (prev == null) continue
            if (g.sport == Sport.FOOTBALL && (fav != null || every || watched)) {
                out +=
                    football(g, prev, fav).filter { alert ->
                        !watched || (if (alert.kind == AlertKind.RED_CARD) Moment.RED else Moment.GOAL) in selected
                    }
                if (Moment.HALF in selected && !prev.breakAfter && g.breakAfter && g.period == 1) {
                    out += Alert("half:${g.id}", AlertKind.HALF_TIME, g.sport, fav != null, g)
                }
            }
            if (g.off != null) {
                val followed = fav != null || watched || every
                if (followed && prev.off != g.off) {
                    out += Alert("off:${g.id}", AlertKind.OFF, g.sport, fav != null, g, teamName = fav?.name)
                }
                if (watched && g.over) prefs.setWatch(g.id, false)
            } else if ((prev.state != GameState.POST || prev.off != null) && g.state == GameState.POST) {
                val key = "ft:${g.id}"
                when {
                    watched && Moment.FINAL !in selected -> Unit
                    fav != null -> out += Alert(key, AlertKind.FULL_TIME, g.sport, true, g, teamName = fav.name)
                    watched || every -> out += Alert(key, AlertKind.FULL_TIME, g.sport, false, g)
                }
                if (watched) prefs.setWatch(g.id, false)
            }
        }
        out += ranks()
        markSent(sent, out.filter { it.kind == AlertKind.SOON }.map { it.key })
        return out
    }

    private fun football(
        g: Game,
        prev: Game,
        fav: FavTeam?,
    ): List<Alert> =
        buildList {
            for ((side, old) in listOf(g.home to prev.home, g.away to prev.away)) {
                val score = side.score ?: continue
                val before = old.score ?: if (prev.state == GameState.PRE) 0 else continue
                val goals = g.events.filter { it.teamId == side.teamId && it.kind == EventKind.GOAL }
                val kind =
                    when {
                        fav == null -> AlertKind.GOAL
                        fav.id == side.teamId -> AlertKind.GOAL_FOR
                        else -> AlertKind.GOAL_AGAINST
                    }
                val prefix = "goal:${g.leagueId}:${g.id}:${side.teamId}:"
                if (score < before) pendingGoals.removeAll { it.startsWith(prefix) }
                // A late scorer updates the same notification silently, even if another goal followed.
                goals.take(score.coerceAtLeast(0)).forEachIndexed { index, event ->
                    val key = prefix + (index + 1)
                    if (!event.player.isNullOrBlank() && pendingGoals.remove(key)) {
                        add(Alert(key, kind, g.sport, fav != null, g, event, teamName = fav?.name, updateOnly = true))
                    }
                }
                if (score > before && prev.state != GameState.POST) {
                    val key = prefix + score
                    val event = goals.getOrNull(score - 1)
                    if (event?.player.isNullOrBlank()) pendingGoals.add(key)
                    add(Alert(key, kind, g.sport, fav != null, g, event, teamName = fav?.name))
                }
                if (g.state == GameState.POST) pendingGoals.removeAll { it.startsWith(prefix) }
            }
            val cards = prev.events.filter { it.kind == EventKind.RED_CARD }.map { it.teamId to it.clock }.toSet()
            g.events.filter { it.kind == EventKind.RED_CARD && g.has(it.teamId) && (it.teamId to it.clock) !in cards }.forEach { e ->
                add(Alert("red:${g.id}:${e.teamId}:${e.clock}", AlertKind.RED_CARD, g.sport, fav != null, g, e, teamName = fav?.name))
            }
        }

    /**
     * Basketball and volleyball: a period end (also one missed between two readings: only the latest is said). Volleyball
     * adds the tie-break (5th set). Basketball adds the favourite's tight finish (4th quarter or later, 2 minutes or
     * less, gap 5 or less; once a game) and each overtime.
     */
    private fun periods(
        g: Game,
        prev: Game?,
        fav: FavTeam?,
        every: Boolean,
    ): List<Alert> {
        if (g.state != GameState.LIVE) return emptyList()
        val ended = if (g.breakAfter) g.period else g.period - 1
        val said = endedSaid[g.id]
        endedSaid[g.id] = maxOf(said ?: 0, ended)
        if (prev == null || said == null) return emptyList()
        val out = mutableListOf<Alert>()
        if (ended > said && ended >= 1) {
            val key = "q:${g.id}:$ended"
            val kind = if (g.sport == Sport.VOLLEYBALL) AlertKind.SET_END else AlertKind.QUARTER_END
            if (fav != null) {
                out += Alert(key, kind, g.sport, true, g, teamName = fav.name, period = ended)
            } else if (every) {
                out += Alert(key, kind, g.sport, false, g, period = ended)
            }
        }
        if (fav == null) return out
        if (g.sport == Sport.VOLLEYBALL) {
            if (g.period == 5 && prev.period < 5) {
                out += Alert("tb:${g.id}", AlertKind.TIE_BREAK, g.sport, true, g, teamName = fav.name, period = 5)
            }
            return out
        }
        if (g.period >= 5 && g.period > prev.period) {
            out +=
                Alert(
                    "ot:${g.id}:${g.period}",
                    AlertKind.OVERTIME,
                    g.sport,
                    true,
                    g,
                    teamName = fav.name,
                    period = g.period,
                )
        }
        val left = secondsLeft(g.clock)
        val gap = if (g.home.score != null && g.away.score != null) abs(g.home.score - g.away.score) else Int.MAX_VALUE
        if (g.period >= 4 && !g.breakAfter && left != null && left <= 120 && gap <= 5 && closeSaid.add(g.id)) {
            out += Alert("close:${g.id}", AlertKind.CLOSE_FINISH, g.sport, true, g, teamName = fav.name)
        }
        return out
    }

    private fun ranks(): List<Alert> =
        prefs.visibleSports().flatMap { s -> prefs.teams(s).map { s to it } }.mapNotNull { (s, fav) ->
            if (prefs.notify(s) == NotifyLevel.OFF) return@mapNotNull null
            val now = table(s)?.rows?.firstOrNull { it.teamId == fav.id }?.rank ?: return@mapNotNull null
            val key = "rank_${s.key}_${fav.leagueId}_${fav.id}"
            val saved = kv.get(key)?.split(':')?.takeIf { it.size == 2 && it[0] == fav.id }?.get(1)?.toIntOrNull()
            kv.put(key, "${fav.id}:$now")
            if (saved == null || saved == now) {
                null
            } else {
                Alert(
                    "rank:${s.key}:${fav.id}:$saved:$now",
                    AlertKind.RANK,
                    s,
                    true,
                    rank = saved to now,
                    teamName = fav.name,
                )
            }
        }

    /** The live game for the lock screen: the favourite team's first, else a watched one; none when the card is off. */
    fun lockGame(games: List<Game>): Game? {
        if (!prefs.lockCard()) return null
        val live = games.filter { it.state == GameState.LIVE && prefs.enabled(it.sport) }
        return live.firstOrNull { g -> prefs.teams(g.sport).any { g.has(it.id) } }
            ?: live.firstOrNull { it.id in prefs.watches() }
    }

    /**
     * Gece tasarımı B: the game for the status notification: the favourite's live game, else its soonest coming one.
     * Independent of the lock card switch (that one is the separate live card).
     */
    fun dashGame(games: List<Game>): Game? {
        val fav = games.filter { g -> prefs.enabled(g.sport) && prefs.teams(g.sport).any { g.has(it.id) } }
        return fav.firstOrNull { it.state == GameState.LIVE }
            ?: fav.filter { it.state == GameState.PRE && it.start >= clock() }.minByOrNull { it.start }
    }

    /** "soon" keys already said, kept two days ("key@time" pairs). */
    private fun sent(): Map<String, Long> =
        kv.get("sent").orEmpty().split(',').mapNotNull { p ->
            val at = p.substringAfterLast('@', "").toLongOrNull() ?: return@mapNotNull null
            p.substringBeforeLast('@') to at
        }.toMap().filterValues { clock() - it < KEEP }

    private fun markSent(
        old: Map<String, Long>,
        keys: List<String>,
    ) {
        if (keys.isEmpty() && old.size == kv.get("sent").orEmpty().split(',').count { it.isNotBlank() }) return
        kv.put("sent", (old + keys.associateWith { clock() }).entries.joinToString(",") { "${it.key}@${it.value}" })
    }

    companion object {
        const val SOON = 30 * 60_000L
        private const val KEEP = 2 * 24 * 3_600_000L

        /** ADR-0046 polling: 2 minutes while a game is live, 10 within the hour before one, 30 otherwise. */
        fun nextDelay(
            games: List<Game>,
            now: Long,
        ): Long =
            when {
                games.any { it.state == GameState.LIVE } -> 2 * 60_000L
                games.any { it.state == GameState.PRE && it.start - now in 0..3_600_000L } -> 10 * 60_000L
                else -> 30 * 60_000L
            }

/** Seconds left on a period clock: "1:45" or "02:12" (minutes) or "45.3" (last minute, ESPN). */
        fun secondsLeft(clock: String): Int? {
            val c = clock.trim()
            if (c.isEmpty()) return null
            return if (':' in c) {
                val (m, s) = c.split(':', limit = 2)
                (m.toIntOrNull() ?: return null) * 60 + (s.substringBefore('.').toIntOrNull() ?: return null)
            } else {
                c.substringBefore('.').toIntOrNull()
            }
        }

        /** "Galatasaray 2–1 Trabzonspor". */
        fun score(g: Game): String {
            val score = if (g.home.score == null || g.away.score == null) "–" else "${g.home.score}–${g.away.score}"
            return "${g.home.name} $score ${g.away.name}"
        }
    }
}
