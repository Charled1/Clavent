package dev.clavent.sports

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** ADR-0104. Only a validated league code, public game id and dates leave the phone. */
class EspnSource(
    private val prefs: SportsPrefs,
    private val get: suspend (String) -> Result<String>,
) : SportsSource {
    private suspend fun <T> read(
        league: League,
        endpoint: String,
        parse: (String) -> T,
    ): Result<T> {
        val code =
            prefs.espnCode(league)?.takeIf { SportsPrefs.validCode(it) }
                ?: return Result.failure(IllegalStateException("No personal source"))
        val sport = if (league.sport == Sport.FOOTBALL) "soccer" else "basketball"
        val api = if (endpoint == "standings") "v2" else "site/v2"
        return get("https://site.api.espn.com/apis/$api/sports/$sport/$code/$endpoint")
            .mapCatching(parse)
            .fold({ Result.success(it) }, { Result.failure(IllegalStateException("Sports source unavailable")) })
    }

    override suspend fun games(
        league: League,
        from: LocalDate,
        to: LocalDate,
    ): Result<List<Game>> {
        val day = DateTimeFormatter.BASIC_ISO_DATE
        val dates = if (from == to) day.format(from) else "${day.format(from)}-${day.format(to)}"
        return read(league, "scoreboard?dates=$dates&limit=200") { EspnParse.scoreboard(it, league) }
    }

    override suspend fun season(
        league: League,
        teamId: String,
    ): Result<List<Game>> {
        if (!ID.matches(teamId)) return Result.failure(IllegalArgumentException("Invalid team id"))
        return read(league, "teams/$teamId/schedule") { EspnParse.scoreboard(it, league).filter { game -> game.has(teamId) } }
    }

    override suspend fun standings(league: League) = read(league, "standings") { EspnParse.standings(it, league).also { t -> require(t.rows.isNotEmpty()) } }

    override suspend fun teams(league: League) = read(league, "teams") { EspnParse.teams(it, league).also { t -> require(t.isNotEmpty()) } }

    override suspend fun summary(
        league: League,
        gameId: String,
    ): Result<MatchSummary?> {
        if (!ID.matches(gameId)) return Result.failure(IllegalArgumentException("Invalid game id"))
        return read(league, "summary?event=$gameId") { EspnParse.summary(it) }
    }

    private companion object {
        val ID = Regex("[0-9]{1,20}")
    }
}
