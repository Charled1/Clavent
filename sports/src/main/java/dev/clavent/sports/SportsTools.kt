package dev.clavent.sports

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val GROUP = "sports"
private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val SPORT_KEYS = Sport.entries.map { it.key }

/**
 * ADR-0046: Clavent's sports tools. Reads are untrusted external data; a switched-off sport is ignored everywhere and
 * only the user turns one on (sports_set asks first).
 */
fun sportsTools(
    hub: SportsHub,
    /** Approval title for switching a sport on, given its name. */
    enableTitle: (String) -> String,
): List<PhoneTool> {
    val f = SportsFormat(hub)
    return listOf(
        TodayTool(hub, f),
        LiveTool(hub, f),
        MatchTool(hub, f),
        StandingsTool(hub),
        WhatIfTool(hub),
        TeamTool(hub, f),
        SearchTool(hub),
        SettingsTool(hub),
        SetTool(hub, enableTitle),
        WatchTool(hub),
    )
}

class SportsFormat(
    private val hub: SportsHub,
) {
    companion object {
        /** The summary part of sports_match: statistics, events and line-ups; empty parts are left out. */
        fun summaryText(s: MatchSummary): String =
            buildList {
                if (s.stats.isNotEmpty()) add("Statistics:\n" + s.stats.joinToString("\n") { "${it.label}: ${it.home} – ${it.away}" })
                if (s.events.isNotEmpty()) add("Events:\n" + s.events.joinToString("\n"))
                s.lineups.forEach { l ->
                    add(
                        l.team + (l.formation?.let { " ($it)" } ?: "") + ":\n" + l.starters.joinToString(", ") +
                            (if (l.cameOn.isEmpty()) "" else "\nOn: " + l.cameOn.joinToString(", ")),
                    )
                }
            }.joinToString("\n\n")
    }

    fun leagueName(id: String) = hub.leagueById(id)?.name ?: id

    fun score(g: Game): String =
        if (g.home.score == null || g.away.score == null) {
            "${g.home.name} – ${g.away.name}"
        } else {
            "${g.home.name} ${g.home.score}–${g.away.score} ${g.away.name}"
        }

    fun line(g: Game): String {
        val time = HM.format(Instant.ofEpochMilli(g.start).atZone(hub.zone))
        val head =
            when (g.state) {
                GameState.LIVE -> "LIVE ${clock(g)}".trim()
                GameState.PRE -> time
                GameState.POST -> g.off?.said?.uppercase() ?: g.clock.ifEmpty { "FT" }
            }
        val star = if (hub.isFavorite(g)) "★ " else ""
        return "$head · ${leagueName(g.leagueId)} · $star${score(g)} [${g.id}]" + (g.tv?.let { " · TV $it" } ?: "") + (g.otherScore?.let { (h, a) -> " · sources disagree, another says $h–$a" } ?: "")
    }

    /** Basketball's quarter in English for Clavent: "Q3 4:12", "end of Q3", "OT 2:10". */
    private fun clock(g: Game): String =
        when {
            g.sport == Sport.FOOTBALL || g.period == 0 -> g.clock
            g.sport == Sport.VOLLEYBALL -> if (g.breakAfter) "end of set ${g.period}" else "set ${g.period}"
            g.breakAfter && g.period <= 4 -> "end of Q${g.period}"
            g.period > 4 -> "OT ${g.clock}"
            else -> "Q${g.period} ${g.clock}"
        }

    fun detail(g: Game): String {
        val names = mapOf(g.home.teamId to g.home.name, g.away.teamId to g.away.name)
        val kindOf = { e: GameEvent -> if (e.kind == EventKind.GOAL) "goal" else "red card" }
        val events =
            g.events.map { e ->
                "${kindOf(e)} ${e.clock} ${names[e.teamId] ?: e.teamId}" + (e.player?.let { " ($it)" } ?: "")
            }
        val periods = g.periods.mapIndexed { i, (h, a) -> "P${i + 1} $h-$a" }
        return (listOf(line(g)) + events + listOfNotNull(periods.joinToString(" · ").ifEmpty { null })).joinToString("\n")
    }
}

/** The sport named in the call, or a reply saying it is unknown, sourceless or switched off. */
private fun Args.sportOrReply(hub: SportsHub): Pair<Sport?, ToolResult?> {
    val key = str("sport") ?: return null to null
    val s = Sport.byKey(key) ?: return null to ToolResult("Unknown sport $key; one of ${SPORT_KEYS.joinToString()}", Effect.FAILED)
    if (s !in Leagues.sports() || !hub.sportCovered(s)) {
        return null to ToolResult("${s.key} has no data source yet.", Effect.FAILED)
    }
    if (!hub.prefs.enabled(s)) return null to off(s)
    return s to null
}

/** A league whose sport no keyed or mapped source covers yet, answered honestly instead of invented data. */
private fun coveredReply(
    hub: SportsHub,
    league: League,
): ToolResult? {
    val uncovered = ToolResult("${league.sport.key} has no data source yet.", Effect.FAILED)
    val catalogCovered = hub.covers(league)
    val mapped = hub.mappingForLeague(league.id) != null
    return if (hub.sportCovered(league.sport) && (catalogCovered || mapped)) null else uncovered
}

/**
 * Without a live-football-api key the keyed source cannot answer; say so instead of failing quietly.
 * A connected mapping can still answer its leagues, so the key message only blocks when nothing is mapped.
 */
private fun noKeyReply(hub: SportsHub): ToolResult? = if (hub.lacksKey()) ToolResult(NO_KEY, Effect.FAILED) else null

private const val NO_KEY = "live-football-api key is not set; key_ask with place service.live-football-api asks for it in the chat."

/** True while no source of football can answer without the user's key. */
fun SportsHub.lacksKey(): Boolean = !prefs.personal && !liveFootballKeyPresent() && !hasMappedSource()

private fun off(s: Sport) = ToolResult("${s.key} is switched off (Ayarlar › Spor). Ask the user before turning it on with sports_set.", Effect.NO_CHANGE)

/** A league by id or name among switched-on sports. */
private fun SportsHub.league(q: String): League? {
    val f = SportsHub.fold(q)
    val catalog = catalogLeagues()
    return catalog.firstOrNull { it.id == q.trim() }
        ?: catalog.firstOrNull { SportsHub.fold(it.name) == f }
        ?: catalog.firstOrNull { SportsHub.fold(it.name).contains(f) }
}

private fun day(
    args: Args,
    hub: SportsHub,
): Result<LocalDate> = runCatching { args.str("date")?.let(LocalDate::parse) ?: hub.today() }

private class TodayTool(
    private val hub: SportsHub,
    private val f: SportsFormat,
) : SimpleTool(
        "sports_today",
        GROUP,
        Risk.READ,
        "Games of a day in the user's sports area: followed leagues of switched-on sports and the favourite team's games " +
            "(★). Filter by sport, league or team name. Each line ends with the game id for sports_match / sports_watch.",
        {
            string("date", "yyyy-MM-dd; default today")
            string("sport", "Only this sport", enum = SPORT_KEYS)
            string("league", "A league id or name (also one that is not followed)")
            string("team", "Only games of teams whose name contains this")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val (sport, reply) = args.sportOrReply(hub)
        (reply ?: noKeyReply(hub))?.let { return it }
        val date = day(args, hub).getOrElse { return ToolResult("date must be yyyy-MM-dd", Effect.FAILED) }
        val leagues =
            args.str("league")?.let { q ->
                val l = hub.league(q) ?: return ToolResult("Unknown league $q; see sports_search", Effect.FAILED)
                coveredReply(hub, l)?.let { return it }
                if (!hub.prefs.enabled(l.sport)) return off(l.sport)
                listOf(l)
            } ?: hub.boardLeagues().filter { sport == null || it.sport == sport }
        if (leagues.isEmpty()) return ToolResult("No followed league in switched-on sports.", Effect.NO_CHANGE)
        val board = hub.gamesOf(leagues, date)
        val team = args.str("team")?.let(SportsHub::fold)
        val games =
            board.games.filter {
                    g ->
                team == null || SportsHub.fold(g.home.name).contains(team) || SportsHub.fold(g.away.name).contains(team)
            }
        val lines =
            games.map(f::line) + board.failed.map { "${it.name}: could not be read right now" } +
                listOfNotNull(board.staleAtMs?.let { "Last known data: ${java.time.Instant.ofEpochMilli(it)}. Check sports_settings." })
        if (lines.isEmpty()) return ToolResult("No games on $date.", Effect.NO_CHANGE)
        return ToolResult(untrusted("sports", lines.joinToString("\n")), Effect.NO_CHANGE)
    }
}

private class LiveTool(
    private val hub: SportsHub,
    private val f: SportsFormat,
) : SimpleTool(
        "sports_live",
        GROUP,
        Risk.READ,
        "Games live right now in the user's followed leagues of switched-on sports, with goals, cards and period scores.",
        {},
    ) {
    override suspend fun run(args: Args): ToolResult {
        val noKey = noKeyReply(hub)
        val board = if (noKey == null) hub.board() else Board(emptyList(), emptyList())
        val live = board.games.filter { it.state == GameState.LIVE }
        val warning = board.staleAtMs?.let { "Last known data: ${java.time.Instant.ofEpochMilli(it)}. Check sports_settings.\n" }.orEmpty()
        return when {
            noKey != null -> noKey
            board.failed.isNotEmpty() && live.isEmpty() -> ToolResult("Source unavailable. Check sports_settings.", Effect.FAILED)
            live.isEmpty() -> ToolResult("${warning}Nothing live right now in followed leagues.", Effect.NO_CHANGE)
            else -> ToolResult(untrusted("sports", warning + live.joinToString("\n\n", transform = f::detail)), Effect.NO_CHANGE)
        }
    }
}

private class MatchTool(
    private val hub: SportsHub,
    private val f: SportsFormat,
) : SimpleTool(
        "sports_match",
        GROUP,
        Risk.READ,
        "One game in detail (score, clock, goals and red cards, period scores, channel) by its id from sports_today; " +
            "once it has started also team statistics, cards and substitutions and the line-ups where the source has them.",
        {
            string("id", "Game id from sports_today", required = true)
            string("date", "yyyy-MM-dd of the game when it is not today")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        noKeyReply(hub)?.let { return it }
        val id = args.reqStr("id")
        val date = day(args, hub).getOrElse { return ToolResult("date must be yyyy-MM-dd", Effect.FAILED) }
        val followed = hub.gamesOf(hub.boardLeagues(), date)
        val board = if (followed.games.any { it.id == id }) followed else hub.gamesOf(hub.visibleLeagues(), date)
        val g =
            board.games.firstOrNull { it.id == id }
                ?: return ToolResult("No game on $date in switched-on sports; use sports_today.", Effect.FAILED)
        val stale = board.staleAtMs?.let { "Last known data: ${Instant.ofEpochMilli(it)}.\n" }.orEmpty()
        val personal = hub.leagueById(g.leagueId)?.let(hub.prefs::espnCode) != null
        val extra =
            if (g.state == GameState.PRE && !personal) null else hub.summary(g).getOrNull()?.let { SportsFormat.summaryText(it) }?.ifEmpty { null }
        return ToolResult(untrusted("sports", stale + f.detail(g) + (extra?.let { "\n\n$it" } ?: "")), Effect.NO_CHANGE)
    }
}

/** Table rows as text lines, with a group header whenever the group changes. */
private fun standingsLines(
    hub: SportsHub,
    league: League,
    table: Standings,
): List<String> {
    val fav = hub.prefs.teams(league.sport).map { it.id }
    val unit = if (league.sport == Sport.BASKETBALL) "record" else "pts"
    var group: String? = null
    return table.rows.map { r ->
        (if (r.group != null && r.group != group) "${r.group}:\n".also { group = r.group } else "") +
            "${r.rank}. ${if (r.teamId in fav) "★ " else ""}${r.name} · ${r.played} played · ${r.points} $unit" +
            (r.diff.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") + (r.note?.let { " · $it" } ?: "") + " [${r.teamId}]"
    }
}

private class StandingsTool(
    private val hub: SportsHub,
) : SimpleTool(
        "sports_standings",
        GROUP,
        Risk.READ,
        "A league's table (rank, played, points, difference, zone such as Champions League or relegation).",
        { string("league", "League id or name", required = true) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val q = args.reqStr("league")
        val l = hub.league(q) ?: return ToolResult("Unknown league $q; see sports_search", Effect.FAILED)
        coveredReply(hub, l)?.let { return it }
        noKeyReply(hub)?.let { return it }
        if (!hub.prefs.enabled(l.sport)) return off(l.sport)
        val t = hub.standings(l).getOrElse { return ToolResult("${l.name}: could not be read right now (${it.message}).", Effect.FAILED) }
        if (t.rows.isEmpty()) return ToolResult("${l.name} has no table right now.", Effect.NO_CHANGE)
        val text =
            (
                t.staleAtMs?.let {
                    "Last known data: ${Instant.ofEpochMilli(it)}.\n"
                } ?: ""
            ) + "${l.name}\n" + (hub.prefs.rules(l.id)?.let { "$it\n" } ?: "") + standingsLines(hub, l, t).joinToString("\n")
        return ToolResult(untrusted("sports", text), Effect.NO_CHANGE)
    }
}

/** How sports_search writes a team, so its line can be passed back: "Fenerbahçe (basketball, EuroLeague)". */
private fun teamLabel(
    hub: SportsHub,
    t: Team,
): String {
    val l = hub.leagueById(t.leagueId)
    return "${t.name} (${l?.sport?.key}, ${l?.name})"
}

/**
 * One team for a name: an exact name wins, else a single match. Orion t4: the same club plays several sports, so the
 * name may carry "(sport, League)" as sports_search writes it, and a clash left over goes to the favourite team.
 * Otherwise the reply lists the candidates in that form.
 */
private suspend fun SportsHub.oneTeam(
    query: String,
    sport: Sport? = null,
): Result<Team> {
    val form = Regex("""^(.+?)\s*\(([^,()]+),\s*([^()]+)\)\s*$""").find(query.trim())
    val q = form?.groupValues?.get(1)?.trim() ?: query.trim()
    val inSport = sport ?: form?.let { Sport.byKey(it.groupValues[2].trim()) }
    val inLeague = form?.groupValues?.get(3)?.trim()?.let(SportsHub::fold)
    val all =
        searchTeams(q).distinctBy { it.leagueId + "/" + it.id }.filter { t ->
            val l = leagueById(t.leagueId)
            (inSport == null || l?.sport == inSport) && (inLeague == null || l?.let { SportsHub.fold(it.name) } == inLeague)
        }
    val exact = all.filter { SportsHub.fold(it.name) == SportsHub.fold(q) }.ifEmpty { all }
    val fav = exact.filter { t -> favorites().any { it.leagueId == t.leagueId && it.id == t.id } }
    val pick = exact.singleOrNull() ?: fav.singleOrNull()
    val message =
        if (all.isEmpty()) {
            "No team named $query in switched-on sports."
        } else {
            val candidates = all.take(8).joinToString(transform = { teamLabel(this, it) })
            "Several teams match $query: $candidates; pass one as written or give sport."
        }
    return pick?.let { Result.success(it) } ?: Result.failure(IllegalArgumentException(message))
}

private class TeamTool(
    private val hub: SportsHub,
    private val f: SportsFormat,
) : SimpleTool(
        "sports_team",
        GROUP,
        Risk.READ,
        "A team's recent and coming games (two weeks either side) and its rank in the league table.",
        {
            string("team", "Team name, or a line from sports_search such as Fenerbahçe (basketball, EuroLeague)", required = true)
            boolean("season", "Return the season games supplied by a team schedule endpoint")
            string("sport", "The sport, when clubs of several sports share the name", enum = SPORT_KEYS)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val sportText = args.str("sport")
        val sport = sportText?.let { Sport.byKey(it) }
        val badSport =
            if (sportText != null && sport == null) {
                ToolResult("Unknown sport $sportText; one of ${SPORT_KEYS.joinToString()}", Effect.FAILED)
            } else {
                null
            }
        (badSport ?: noKeyReply(hub))?.let { return it }
        val t = hub.oneTeam(args.reqStr("team"), sport).getOrElse { return ToolResult(it.message ?: "not found", Effect.FAILED) }
        val l = hub.leagueById(t.leagueId) ?: return ToolResult("Unknown league ${t.leagueId}", Effect.FAILED)
        val today = hub.today()
        if (args.bool("season") == true) {
            val season = hub.season(l, t.id).getOrElse { return ToolResult("Schedule unavailable.", Effect.FAILED) }
            val text =
                season.sortedBy { it.start }.joinToString("\n") { game ->
                    "${Instant.ofEpochMilli(game.start).atZone(hub.zone).toLocalDate()} ${f.line(game)}"
                }
            return ToolResult(untrusted("sports", text.ifBlank { "No games supplied." }), Effect.NO_CHANGE)
        }
        val games = hub.gamesOf(listOf(l), today.minusDays(14), today.plusDays(14)).games.filter { it.has(t.id) }.sortedBy { it.start }
        val past = games.filter { it.state == GameState.POST }.takeLast(3)
        val now = games.filter { it.state == GameState.LIVE }
        val next = games.filter { it.state == GameState.PRE }.take(3)
        val rank = hub.standings(l).getOrNull()?.rows?.firstOrNull { it.teamId == t.id }
        val head = "${t.name} · ${l.name}" + (rank?.let { " · rank ${it.rank}, ${it.points} after ${it.played}" } ?: "")
        val body =
            buildList {
                add(head)
                if (now.isNotEmpty()) add("Live:\n" + now.joinToString("\n", transform = f::line))
                if (past.isNotEmpty()) add("Recent:\n" + past.joinToString("\n", transform = f::line))
                if (next.isNotEmpty()) {
                    val coming =
                        next.joinToString("\n") { g ->
                            val day = Instant.ofEpochMilli(g.start).atZone(hub.zone).toLocalDate()
                            "$day ${f.line(g)}"
                        }
                    add("Coming:\n$coming")
                }
            }
        return ToolResult(untrusted("sports", body.joinToString("\n")), Effect.NO_CHANGE)
    }
}

private class SearchTool(
    private val hub: SportsHub,
) : SimpleTool(
        "sports_search",
        GROUP,
        Risk.READ,
        "Find teams and leagues by name in switched-on sports (to get the right name or league id).",
        { string("query", "Part of a team or league name", required = true) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val noKey = noKeyReply(hub)
        val q = args.reqStr("query")
        val leagues =
            if (noKey == null) {
                hub.visibleLeagues().filter { SportsHub.fold(it.name).contains(SportsHub.fold(q)) || it.id == q }
                    .map { "league ${it.id}: ${it.name} (${it.sport.key})" }
            } else {
                emptyList()
            }
        val teams =
            if (noKey == null) {
                hub.searchTeams(q).distinctBy { it.leagueId + "/" + it.id }.take(20).map { teamLabel(hub, it) }
            } else {
                emptyList()
            }
        return when {
            noKey != null -> noKey
            leagues.isEmpty() && teams.isEmpty() ->
                ToolResult("Nothing matches $q in switched-on sports.", Effect.NO_CHANGE)
            else -> ToolResult(untrusted("sports", (leagues + teams).joinToString("\n")), Effect.NO_CHANGE)
        }
    }
}

private class SettingsTool(
    private val hub: SportsHub,
) : SimpleTool(
        "sports_settings",
        GROUP,
        Risk.READ,
        "The user's sports settings: which sports are on, favourite team per sport, followed leagues, " +
            "alert level, lock screen card, watches.",
        {},
    ) {
    override suspend fun run(args: Args): ToolResult {
        val p = hub.prefs
        val lines =
            Leagues.sports().map { s ->
                val leagues = Leagues.of(s).filter { it.id in p.followed() }.joinToString { it.name }.ifEmpty { "none" }
                val onOff = if (p.enabled(s)) "on" else "off"
                val team = p.teams(s).joinToString { it.name }.ifEmpty { "none" }
                val alerts = p.notify(s).name.lowercase()
                "${s.key}: $onOff · team $team · alerts $alerts · leagues: $leagues"
            } + "lock screen live card: ${if (p.lockCard()) "on" else "off"}" + "watches: ${p.watches().joinToString { id -> "$id (${p.moments(id).joinToString()})" }.ifEmpty { "none" }}"
        val failed = p.failedFeeds().toSet()
        val feeds =
            if (!p.personal) {
                emptyList()
            } else {
                Leagues.ALL.map { league ->
                    val state = if (league.id in failed) "unavailable" else "configured"
                    "${league.id}: ${p.feed(league)} ${p.espnCode(league).orEmpty()} $state"
                } + "Live refresh: ${p.refreshMinutes()} min. Undo: ${p.canUndoFeed()}"
            }
        return ToolResult(untrusted("sports", (lines + feeds).joinToString("\n")), Effect.NO_CHANGE)
    }
}

private class SetTool(
    private val hub: SportsHub,
    private val enableTitle: (String) -> String,
) : SimpleTool(
        "sports_set",
        GROUP,
        Risk.WRITE,
        "Change the user's sports settings. Turning a sport on asks the user first; never do it unasked. team: the " +
            "favourite team in that sport (\"none\" clears); alerts: off, default (goals/periods + full time) or every " +
            "(every score). follow / unfollow: league id or name. Tell the user what changed.",
        {
            string("sport", "The sport the change is about", enum = SPORT_KEYS)
            boolean("enabled", "Switch the sport on or off")
            string("team", "Favourite team name in that sport, or none")
            string("team_action", "Change one team or replace the primary team", enum = listOf("add", "remove", "primary"))
            string("alerts", "Alert level for other followed games", enum = listOf("off", "default", "every"))
            string("follow", "League id or name to follow")
            string("unfollow", "League id or name to stop following")
            boolean("lock_card", "Live game card on the lock screen")
            string("feed_league", "Personal build: exact league id for a source change, separate from other settings")
            string("feed", "ESPN or off. Use vault only on an explicit user request; calls may cost credits.", enum = listOf("espn", "vault", "off"))
            string("code", "ESPN league path segment, e.g. tur.1. Never a URL.")
            integer("minutes", "Live polling interval in minutes, 1 to 30")
            string("rules_league", "Separate operation: league id for verified rules only. Do not guess missing rules.")
            integer("win", "Points for a win")
            integer("draw", "Points for a draw")
            integer("loss", "Points for a loss")
            integer("qualify", "Last qualification rank, only if verified")
            integer("relegate", "First relegation rank, only if verified")
            boolean("clear_rules", "Remove league rules")
            boolean("undo_feed", "Restore the last source and polling settings")
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val p = hub.prefs
        args.str("rules_league")?.let { id ->
            val league = hub.leagueById(id) ?: return ToolResult("Unknown league.", Effect.FAILED)
            if (league.sport != Sport.FOOTBALL) return ToolResult("Football rules only.", Effect.FAILED)
            val rules =
                if (args.bool("clear_rules") == true) {
                    null
                } else {
                    LeagueRules(
                        args.reqInt("win"),
                        args.reqInt("draw"),
                        args.reqInt("loss"),
                        args.int("qualify"),
                        args.int("relegate"),
                    )
                }
            if (rules != null && !rules.valid()) return ToolResult("Invalid rules.", Effect.FAILED)
            p.setRules(id, rules)
            return ToolResult("League rules updated.", Effect.CHANGED)
        }
        if (args.bool("undo_feed") == true) {
            return if (p.undoFeed()) ToolResult("Source restored.", Effect.CHANGED) else ToolResult("Nothing to restore.", Effect.NO_CHANGE)
        }
        args.str("feed_league")?.let { id ->
            val league = Leagues.byId(id) ?: return ToolResult("Unknown league.", Effect.FAILED)
            val provider = args.str("feed") ?: p.feed(league)
            if (provider == "vault" && !hub.vaultAvailable(league)) return ToolResult("No configured service.", Effect.FAILED)
            val code = args.str("code") ?: p.espnCode(league) ?: league.id
            val minutes = args.int("minutes") ?: p.refreshMinutes()
            if (!p.setFeed(league, provider, code, minutes)) return ToolResult("Invalid or unavailable source.", Effect.FAILED)
            return ToolResult("Source saved. Use undo_feed to restore.", Effect.CHANGED)
        }
        val done = mutableListOf<String>()
        val sport =
            args.str("sport")?.let {
                Sport.byKey(it)?.takeIf {
                        s ->
                    s in Leagues.sports()
                } ?: return ToolResult("Unknown sport $it", Effect.FAILED)
            }
        args.bool("enabled")?.let { on ->
            val s = sport ?: return ToolResult("sport is required with enabled", Effect.FAILED)
            if (on && !p.enabled(s)) {
                if (!ctx.requestApproval(enableTitle(s.key), "")) return ToolResult("The user did not turn ${s.key} on.", Effect.NEEDS_USER)
            }
            p.setEnabled(s, on)
            done += "${s.key} ${if (on) "on" else "off"}"
        }
        args.str("team")?.let { q ->
            val s = sport ?: return ToolResult("sport is required with team", Effect.FAILED)
            if (!p.enabled(s)) return off(s)
            if (q.trim().equals("none", ignoreCase = true)) {
                p.setFavorite(s, null)
                done += "no ${s.key} team"
            } else {
                val action = args.str("team_action") ?: "primary"
                val saved = p.teams(s).singleOrNull { it.id == q || SportsHub.fold(it.name) == SportsHub.fold(q) }
                val team =
                    saved ?: hub.oneTeam(q, s).map { FavTeam(it.id, it.name, it.leagueId) }.getOrElse {
                        return ToolResult(untrusted("sports", it.message ?: "not found"), Effect.FAILED)
                    }
                if (action == "primary") p.setFavorite(s, team) else p.followTeam(s, team, action == "add")
                done += "${s.key} team ${team.name}"
            }
        }
        args.str("alerts")?.let { a ->
            val s = sport ?: return ToolResult("sport is required with alerts", Effect.FAILED)
            val level =
                NotifyLevel.entries.firstOrNull {
                    it.name.equals(a, ignoreCase = true)
                } ?: return ToolResult("alerts: off, default or every", Effect.FAILED)
            p.setNotify(s, level)
            done += "${s.key} alerts ${level.name.lowercase()}"
        }
        for ((key, on) in listOf("follow" to true, "unfollow" to false)) {
            args.str(key)?.let { q ->
                val l = hub.league(q) ?: return ToolResult("Unknown league $q; see sports_search", Effect.FAILED)
                p.setFollowed(l.id, on)
                done += "${if (on) "following" else "stopped following"} ${l.name}"
            }
        }
        args.bool("lock_card")?.let {
            p.setLockCard(it)
            done += "lock screen card ${if (it) "on" else "off"}"
        }
        if (done.isEmpty()) return ToolResult("Nothing to change.", Effect.NO_CHANGE)
        return ToolResult(untrusted("sports", "Changed: ${done.joinToString("; ")}."), Effect.CHANGED)
    }
}

private class WatchTool(
    private val hub: SportsHub,
) : SimpleTool(
        "sports_watch",
        GROUP,
        Risk.WRITE,
        "Select match alerts. Defaults to the final score. off=true removes the watch.",
        {
            string("id", "Game id from sports_today", required = true)
            boolean("off", "Remove the watch")
            string("moments", "Comma separated goal, red, half, final. Football moments except final.")
            string("date", "Game date yyyy-MM-dd; default today")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val id = args.reqStr("id")
        if (args.bool("off") == true) {
            hub.prefs.setWatch(id, false)
            return ToolResult("Watch on $id removed.", Effect.CHANGED)
        }
        val date = day(args, hub).getOrElse { return ToolResult("Invalid date.", Effect.FAILED) }
        val selected =
            args.str("moments")?.split(',')?.map { value ->
                Moment.entries.firstOrNull { it.name.equals(value.trim(), true) }
                    ?: return ToolResult("Unknown moment.", Effect.FAILED)
            }?.toSet() ?: setOf(Moment.FINAL)
        val g =
            hub.board(date).games.firstOrNull { it.id == id }
                ?: hub.gamesOf(hub.visibleLeagues(), date).games.firstOrNull { it.id == id }
                ?: return ToolResult("No game $id today in switched-on sports; use sports_today.", Effect.FAILED)
        if (g.off == Off.CANCELLED) return ToolResult(untrusted("sports", "That game was cancelled: ${SportsFormat(hub).score(g)}."), Effect.NO_CHANGE)
        if (g.over) return ToolResult(untrusted("sports", "That game is already over: ${SportsFormat(hub).score(g)}."), Effect.NO_CHANGE)
        if (g.sport != Sport.FOOTBALL && selected.any { it != Moment.FINAL }) return ToolResult("Football only.", Effect.FAILED)
        hub.prefs.watchMoments(id, selected, g.leagueId)
        return ToolResult(untrusted("sports", "Watching ${SportsFormat(hub).score(g)}: ${selected.joinToString()}"), Effect.CHANGED)
    }
}
