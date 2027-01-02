package dev.clavent.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/** One league of the provider's coverage list (its logo field is never read: logos are not licensed). */
data class ProviderLeague(
    val id: String,
    val name: String,
)

/**
 * Maps catalog leagues to the provider's leagues by name (ADR-0067 §7): exact folded matches first,
 * then a loose containment match, so "Trendyol Süper Lig" finds Süper Lig and "UEFA Europa League"
 * finds the Europa League but not the Conference League. A provider name that starts with a division
 * number ("2. Bundesliga") never loosely matches the top flight.
 */
object LiveFootballLeagueMap {
    fun matchesLeague(
        league: League,
        providerName: String,
    ): Boolean {
        val provider = fold(providerName)
        if (provider.isEmpty()) return false
        val aliases = aliasesOf(league)
        return provider in aliases || loosely(provider, aliases)
    }

    fun providerId(
        league: League,
        providers: List<ProviderLeague>,
    ): String? {
        val aliases = aliasesOf(league)
        return providers.firstOrNull { fold(it.name) in aliases }?.id
            ?: providers.firstOrNull { loosely(fold(it.name), aliases) }?.id
    }

    fun leagueForName(providerName: String): League? = Leagues.ALL.firstOrNull { it.source == Source.LIVE_FOOTBALL && matchesLeague(it, providerName) }

    private fun loosely(
        provider: String,
        aliases: List<String>,
    ): Boolean = !provider.firstOrNull().isDigitValue() && aliases.any { provider.contains(it) }

    private fun Char?.isDigitValue(): Boolean = this != null && isDigit()

    private fun aliasesOf(league: League): List<String> = (listOf(league.name) + league.path.split('|')).map(::fold).filter { it.isNotEmpty() }.distinct()

    private fun fold(name: String): String = SportsHub.fold(name)
}

/**
 * The user's live-football-api answers (matches, standings, coverage, details, lineups) → the app's
 * model. Shapes follow the provider docs; broken or unexpected answers give nothing rather than
 * throwing. Team and league logo fields are deliberately ignored.
 */
object LiveFootballParse {
    private val json = Json { ignoreUnknownKeys = true }
    private const val STATS_MAX = 14
    private const val EVENTS_MAX = 40
    private val FINISHED = setOf("finished", "post", "completed", "ended")

    private fun parse(text: String): JsonObject? {
        val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull()
        return parsed as? JsonObject
    }

    private fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray).orEmpty()

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

    private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

    /** One day's matches of every catalogued football league; the provider date is UTC (its timezone field). */
    fun matches(text: String): List<Game> {
        val data = parse(text)?.get("data")
        val date = data?.get("date")?.str()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return if (data == null || date == null) {
            emptyList()
        } else {
            data["matches"].arr().mapNotNull { runCatching { game(it, date) }.getOrNull() }
        }
    }

    private fun game(
        m: JsonElement,
        date: LocalDate,
    ): Game? {
        fun side(
            s: JsonElement?,
            state: GameState,
            off: Off?,
        ): Side {
            val score = s["score"].str()?.trim()?.toIntOrNull()
            val shown = if (state == GameState.PRE || (off != null && off != Off.SUSPENDED)) null else score
            return Side(s["id"].str().orEmpty(), s["name"].str().orEmpty(), "", shown)
        }
        val id = m["id"].str()
        val league = LiveFootballLeagueMap.leagueForName(m["league"]["name"].str().orEmpty())
        val status = m["status"]
        val live =
            status["is_live"].str() == "true" || status["status"].str() == "live" || status["state"].str() == "inPlay"
        val finishedStatus = status["status"].str()?.lowercase() in FINISHED
        val finishedState = status["state"].str()?.lowercase()?.contains("post") == true
        val finished = finishedStatus || finishedState
        val off = Off.of(status["status"].str()) ?: Off.of(status["state"].str())
        val state =
            if (off != null) {
                GameState.POST
            } else if (live) {
                GameState.LIVE
            } else if (finished) {
                GameState.POST
            } else {
                GameState.PRE
            }
        val kickoff = m["kickoff"].str()?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        val start = LocalDateTime.of(date, kickoff ?: LocalTime.MIDNIGHT).toInstant(ZoneOffset.UTC).toEpochMilli()
        return if (id == null || league == null) {
            null
        } else {
            Game(
                id = id,
                leagueId = league.id,
                sport = Sport.FOOTBALL,
                start = start,
                state = state,
                clock = if (state == GameState.PRE) "" else status["display"].str().orEmpty(),
                home = side(m["home"], state, off),
                away = side(m["away"], state, off),
                off = off,
            )
        }
    }

    fun standings(
        text: String,
        league: League,
    ): Standings {
        val groups = parse(text)?.get("data")?.get("standings").arr()
        val rows =
            groups.flatMap { group ->
                val rows =
                    group["table"].arr().mapNotNull { row ->
                        runCatching {
                            val diffRaw = row["goal_diff"] ?: row["goal_difference"] ?: row["diff"]
                            val diff = diffRaw.str()?.trim()?.toIntOrNull()
                            StandingRow(
                                rank = row["rank"].str()?.trim()?.toIntOrNull() ?: return@mapNotNull null,
                                teamId = row["team"]["id"].str().orEmpty(),
                                name = row["team"]["name"].str().orEmpty(),
                                played = (row["played"] ?: row["games_played"]).str()?.trim()?.toIntOrNull() ?: 0,
                                points = row["points"].str()?.trim().orEmpty(),
                                diff = diff?.let { if (it > 0) "+$it" else "$it" } ?: "",
                                note = row["zone"]["name"].str() ?: row["zone"].str(),
                                group = if (groups.size > 1) group["title"].str() else null,
                            )
                        }.getOrNull()
                    }
                rows.sortedBy { it.rank }
            }
        return Standings(league.id, rows)
    }

    /** The coverage list: countries grouped, leagues flat. */
    fun leagues(text: String): List<ProviderLeague> {
        val data = parse(text)?.get("data") ?: return emptyList()
        return data["data"].arr().flatMap { it["leagues"].arr() }.mapNotNull { l ->
            val id = l["id"].str() ?: return@mapNotNull null
            ProviderLeague(id, l["name"].str().orEmpty())
        }
    }

    /** Statistics and events from live_match_details, line-ups from lineups; anything missing stays empty. */
    fun summary(
        detailsText: String,
        lineupsText: String?,
    ): MatchSummary = details(detailsText).withLineups(lineupsText)

    internal data class Details(
        val summary: MatchSummary,
        val home: String,
        val away: String,
    ) {
        fun withLineups(text: String?) = summary.copy(lineups = lineups(text, home, away))
    }

    internal fun details(detailsText: String): Details {
        val root = parse(detailsText) ?: return Details(MatchSummary(), "", "")
        val data = root["data"] ?: root
        val homeName = data["header"]["home"]["name"].str().orEmpty()
        val awayName = data["header"]["away"]["name"].str().orEmpty()
        val stats =
            data["stats"].arr().mapNotNull { st ->
                val label = st["label"].str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val home = st["home"].str()?.trim() ?: return@mapNotNull null
                val away = st["away"].str()?.trim() ?: return@mapNotNull null
                val suffix = if (st["type"].str() == "possession") "%" else ""
                StatLine(label, home + suffix, away + suffix)
            }.take(STATS_MAX)
        val events =
            data["events"].arr().mapNotNull { e ->
                val kind = e["type"].str() ?: return@mapNotNull null
                val team = if (e["side"].str() == "away") awayName else homeName
                val player = e["detail"]["player"]["name"].str()
                val teamPart = team.ifEmpty { null }?.let { "($it)" }
                val parts = listOfNotNull(e["time"].str()?.let { "$it'" }, kind, player, teamPart)
                parts.joinToString(" ").ifEmpty { null }
            }.take(EVENTS_MAX)
        return Details(MatchSummary(stats, events), homeName, awayName)
    }

    private fun lineups(
        text: String?,
        homeName: String,
        awayName: String,
    ): List<Lineup> {
        /** "31 Ederson (Goalkeeper)": number, name, position, as far as the provider gives them. */
        fun playerLine(p: JsonElement): String? {
            val name = p["name"].str() ?: return null
            val head = listOfNotNull(p["number"].str(), name).joinToString(" ")
            return head + (p["position"].str()?.let { " ($it)" } ?: "")
        }
        val data = text?.let { parse(it)?.get("data") }
        if (data == null) return emptyList()
        val formation = data["formation"]
        return listOf("home" to homeName, "away" to awayName).mapNotNull { (key, team) ->
            val side = data[key]
            val starters = side["starting"].arr().mapNotNull { playerLine(it) }
            if (starters.isEmpty()) {
                null
            } else {
                Lineup(team, formation[key].str(), starters, side["subs"].arr().mapNotNull { playerLine(it) })
            }
        }
    }
}
