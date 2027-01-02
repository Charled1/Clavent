package dev.clavent.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder

/**
 * ADR-0046: ESPN's unofficial site API (scoreboard, standings, teams) → the app's model. Missing required fields
 * invalidate the reading so that the hub can retain the last successful one.
 */
object EspnParse {
    private val json = Json { ignoreUnknownKeys = true }
    private val BREAKS = setOf("STATUS_END_PERIOD", "STATUS_HALFTIME")

    // ESPN writes "2026-11-29T10:30Z" (no seconds).
    private val TIME: DateTimeFormatter =
        DateTimeFormatterBuilder().append(DateTimeFormatter.ISO_LOCAL_DATE).appendLiteral('T')
            .appendPattern("HH:mm[:ss]").appendOffset("+HH:MM", "Z").toFormatter()

    private fun parse(text: String): JsonObject? = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()

    private fun JsonElement?.obj() = this as? JsonObject

    private fun JsonElement?.arr() = (this as? JsonArray).orEmpty()

    private fun JsonElement?.str() = (this as? JsonPrimitive)?.contentOrNull

    private operator fun JsonElement?.get(key: String): JsonElement? = obj()?.get(key)

    const val SUMMARY_STATS_MAX = 14
    private const val SUMMARY_EVENTS_MAX = 40
    private val EVENT_KINDS = Regex("goal|card|substitution|penalty")

    /**
     * ESPN summary?event= (Clavent request 2026-12-05): team statistics (home first; ratios other than possession are left
     * out, ESPN writes them as 0.4 for 40 %), goals, cards and substitutions, and the line-ups. Anything missing is empty.
     */
    fun summary(text: String): MatchSummary {
        val root = parse(text) ?: return MatchSummary()
        val teams = root["boxscore"]["teams"].arr().sortedBy { if (it["homeAway"].str() == "away") 1 else 0 }
        val stats =
            if (teams.size != 2) {
                emptyList()
            } else {
                val away = teams[1]["statistics"].arr().associate { it["name"].str() to it["displayValue"].str() }
                teams[0]["statistics"].arr().mapNotNull { st ->
                    val name = st["name"].str() ?: return@mapNotNull null
                    val label = st["label"].str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val pct = name == "possessionPct"
                    if (name.endsWith("Pct") && !pct) return@mapNotNull null
                    val h = st["displayValue"].str() ?: return@mapNotNull null
                    val a = away[name] ?: return@mapNotNull null
                    if (pct) StatLine(label, "$h%", "$a%") else StatLine(label, h, a)
                }.take(SUMMARY_STATS_MAX)
            }
        val events =
            root["keyEvents"].arr().mapNotNull { e ->
                val kind = e["type"]["type"].str() ?: return@mapNotNull null
                if (!EVENT_KINDS.containsMatchIn(kind)) return@mapNotNull null
                val what = e["shortText"].str() ?: e["type"]["text"].str() ?: return@mapNotNull null
                val clock = e["clock"]["displayValue"].str().orEmpty()
                val team = e["team"]["displayName"].str()
                listOf(clock, what).filter { it.isNotEmpty() }.joinToString(" ") + (team?.let { " ($it)" } ?: "")
            }.take(SUMMARY_EVENTS_MAX)
        val lineups =
            root["rosters"].arr().sortedBy { if (it["homeAway"].str() == "away") 1 else 0 }.mapNotNull { r ->
                val team = r["team"]["displayName"].str() ?: return@mapNotNull null
                val players = r["roster"].arr()
                val starting = players.filter { it["starter"].bool() }
                val placed = onPitch(starting, r["formation"].str())
                val starters =
                    (placed ?: starting).mapNotNull { p ->
                        val name = p["athlete"]["displayName"].str() ?: return@mapNotNull null
                        val pos = p["position"]["abbreviation"].str()
                        listOfNotNull(p["jersey"].str(), name).joinToString(" ") + (pos?.let { " ($it)" } ?: "")
                    }
                val cameOn = players.filter { it["subbedIn"].bool() }.mapNotNull { it["athlete"]["displayName"].str() }
                if (starters.isEmpty()) null else Lineup(team, r["formation"].str(), starters, cameOn, placed != null && starters.size == starting.size)
            }
        return MatchSummary(stats, events, lineups)
    }

    /**
     * The eleven from the goalkeeper forward, each line from left to right. The source's own place numbers follow no lines
     * (4 is a midfielder, 5 a centre back), so the positions decide. Null when they do not tell which line someone is in.
     */
    private fun onPitch(
        players: List<JsonElement>,
        formation: String?,
    ): List<JsonElement>? {
        val rows = listOf(1) + (formation?.split('-')?.map { it.toIntOrNull() ?: return null } ?: return null)
        if (rows.sum() != players.size) return null
        val sorted = players.map { (depth(it["position"]["abbreviation"].str().orEmpty()) ?: return null) to it }.sortedBy { it.first }
        val out = mutableListOf<JsonElement>()
        for (size in rows) {
            val line = sorted.subList(out.size, out.size + size)
            val next = sorted.getOrNull(out.size + size)
            if (next != null && next.first <= line.last().first) return null
            out += line.sortedBy { side(it.second["position"]["abbreviation"].str().orEmpty()) }.map { it.second }
        }
        return out
    }

    private fun depth(position: String): Int? =
        when (position.substringBefore('-')) {
            "G" -> 0
            "SW", "CD", "CB", "LB", "RB", "D" -> 1
            "LWB", "RWB" -> 2
            "DM" -> 3
            "CM", "LM", "RM", "M" -> 4
            "AM" -> 5
            "CF", "LF", "RF" -> 6
            "F", "S" -> 7
            else -> null
        }

    private fun side(position: String): Int =
        when {
            position.endsWith("-L") -> 1
            position.endsWith("-R") -> 3
            position.startsWith("L") -> 0
            position.startsWith("R") -> 4
            else -> 2
        }

    private fun JsonElement?.bool() = (this as? JsonPrimitive)?.booleanOrNull == true

    fun scoreboard(
        text: String,
        league: League,
    ): List<Game> {
        val events = parse(text)?.get("events") as? JsonArray ?: error("Missing scoreboard")
        val games =
            events.mapNotNull { event ->
                runCatching { game(event, league) }.getOrNull()?.takeIf { g ->
                    g.id.isNotBlank() &&
                        listOf(g.home, g.away).all {
                            it.teamId.isNotBlank() && it.name.isNotBlank() && (g.state == GameState.PRE || g.off != null || it.score != null)
                        }
                }
            }
        // One odd game (postponed, no opponent yet) is left out; a day where most are unreadable means the source changed.
        require(games.size * 2 >= events.size) { "Incomplete events" }
        return games
    }

    private fun game(
        e: JsonElement,
        league: League,
    ): Game? {
        val id = e["id"].str() ?: return null
        val comp = e["competitions"].arr().firstOrNull() ?: return null
        val status = e["status"] ?: comp["status"]
        val type = status["type"]
        val off = Off.of(type["name"].str())
        val state =
            when (if (off != null) "post" else type["state"].str()) {
                "pre" -> GameState.PRE
                "in" -> GameState.LIVE
                "post" -> GameState.POST
                else -> return null
            }
        val sides = comp["competitors"].arr()
        val home = sides.firstOrNull { it["homeAway"].str() == "home" } ?: return null
        val away = sides.firstOrNull { it["homeAway"].str() == "away" } ?: return null
        val start = OffsetDateTime.parse(e["date"].str() ?: return null, TIME).toInstant().toEpochMilli()
        val clock =
            when (state) {
                GameState.PRE -> ""
                GameState.LIVE -> status["displayClock"].str().orEmpty()
                GameState.POST -> type["shortDetail"].str().orEmpty()
            }
        val events =
            if (league.sport != Sport.FOOTBALL) {
                emptyList()
            } else {
                comp["details"].arr().mapNotNull { d ->
                    val kind =
                        when {
                            d["scoringPlay"].bool() && !d["shootout"].bool() -> EventKind.GOAL
                            d["redCard"].bool() -> EventKind.RED_CARD
                            else -> return@mapNotNull null
                        }
                    val who = d["athletesInvolved"].arr().firstOrNull()
                    GameEvent(kind, d["clock"]["displayValue"].str().orEmpty(), d["team"]["id"].str().orEmpty(), who?.get("shortName").str() ?: who?.get("displayName").str())
                }
            }
        val periods: List<Pair<Int, Int>> =
            run {
                val h = home["linescores"].arr()
                val a = away["linescores"].arr()
                if (league.sport == Sport.FOOTBALL) {
                    emptyList()
                } else {
                    h.zip(a).map { (x, y) ->
                        val left = x["value"].str()?.toDoubleOrNull()?.toInt() ?: return@run emptyList()
                        val right = y["value"].str()?.toDoubleOrNull()?.toInt() ?: return@run emptyList()
                        left to right
                    }
                }
            }
        val tv = comp["broadcasts"].arr().flatMap { it["names"].arr().mapNotNull { n -> n.str() } }.distinct().joinToString(", ").ifEmpty { null }
        return Game(
            id = id,
            leagueId = league.id,
            sport = league.sport,
            start = start,
            state = state,
            clock = clock,
            home = side(home, state, off),
            away = side(away, state, off),
            periods = periods,
            events = events,
            tv = tv,
            period = status["period"].str()?.toIntOrNull() ?: 0,
            breakAfter = state == GameState.LIVE && type["name"].str() in BREAKS,
            off = off,
        )
    }

    private fun side(
        c: JsonElement,
        state: GameState,
        off: Off?,
    ): Side {
        val t = c["team"]
        return Side(
            teamId = t["id"].str().orEmpty(),
            name = t["displayName"].str().orEmpty(),
            abbr = t["abbreviation"].str().orEmpty(),
            score = if (state == GameState.PRE || (off != null && off != Off.SUSPENDED)) null else (c["score"].str() ?: c["score"]["displayValue"].str())?.toIntOrNull()?.takeIf { it >= 0 },
        )
    }

    fun standings(
        text: String,
        league: League,
    ): Standings {
        val root = parse(text) ?: return Standings(league.id, emptyList())
        val children = root["children"].arr()
        val groups: List<Pair<String?, List<JsonElement>>> =
            if (children.isEmpty()) {
                listOf(null to root["standings"]["entries"].arr())
            } else {
                children.map { (if (children.size > 1) it["name"].str() else null) to it["standings"]["entries"].arr() }
            }
        val rows =
            groups.flatMap { (group, entries) ->
                entries.mapNotNull { e ->
                    runCatching {
                        val stats = e["stats"].arr().associate { it["name"].str().orEmpty() to it["displayValue"].str().orEmpty() }
                        val t = e["team"]
                        val record = stats["overall"].orEmpty()
                        StandingRow(
                            rank = (stats["rank"] ?: stats["playoffSeed"])?.toIntOrNull() ?: return@mapNotNull null,
                            teamId = t["id"].str().orEmpty(),
                            name = t["displayName"].str().orEmpty(),
                            played =
                                stats["gamesPlayed"]?.toIntOrNull() ?: record.takeIf { it.matches(Regex("[0-9]+-[0-9]+")) }
                                    ?.split('-')?.sumOf { it.toInt() } ?: return@mapNotNull null,
                            points = stats["points"]?.takeIf { it.isNotEmpty() && league.sport == Sport.FOOTBALL } ?: record,
                            diff = stats["pointDifferential"].orEmpty(),
                            note = e["note"]["description"].str(),
                            group = group,
                        )
                    }.getOrNull()
                }.sortedBy { it.rank }
            }
        return Standings(league.id, rows)
    }

    fun teams(
        text: String,
        league: League,
    ): List<Team> =
        parse(text)?.get("sports").arr().flatMap { it["leagues"].arr() }.flatMap { it["teams"].arr() }.mapNotNull { w ->
            val t = w["team"]
            val id = t["id"].str() ?: return@mapNotNull null
            Team(id, t["displayName"].str().orEmpty(), t["abbreviation"].str().orEmpty(), league.id)
        }
}
