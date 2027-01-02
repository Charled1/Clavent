package dev.clavent.sports

/** ADR-0046: the sports the area knows; a sport shows only when the catalog has a league (a source) for it. */
enum class Sport(
    val key: String,
) {
    FOOTBALL("football"),
    BASKETBALL("basketball"),
    VOLLEYBALL("volleyball"),
    ;

    companion object {
        fun byKey(k: String?) = entries.firstOrNull { it.key == k?.trim()?.lowercase() }
    }
}

enum class Region { TR, INT }

/** Where a league's data comes from; NONE leagues are catalogued but have no source yet. */
enum class Source { LIVE_FOOTBALL, NONE }

data class League(
    val id: String,
    val sport: Sport,
    val region: Region,
    val name: String,
    val source: Source,
    /** For LIVE_FOOTBALL: the provider league names to match, separated by '|'. */
    val path: String,
)

enum class GameState { PRE, LIVE, POST }

/** Why a game is not being played although its hour came: it never started, was called off, or stopped part way. */
enum class Off(
    val said: String,
) {
    POSTPONED("postponed"),
    CANCELLED("cancelled"),
    SUSPENDED("suspended"),
    ;

    companion object {
        /** From a source's own status word ("STATUS_POSTPONED", "canceled", "Abandoned"); null when it is none of these. */
        fun of(word: String?): Off? {
            val w = word?.lowercase() ?: return null
            return when {
                "postpone" in w -> POSTPONED
                "cancel" in w -> CANCELLED
                "suspend" in w || "abandon" in w -> SUSPENDED
                else -> null
            }
        }
    }
}

data class Side(
    val teamId: String,
    val name: String,
    val abbr: String,
    /** Null before the game starts. */
    val score: Int?,
)

enum class EventKind { GOAL, RED_CARD }

data class GameEvent(
    val kind: EventKind,
    val clock: String,
    val teamId: String,
    val player: String?,
)

data class Game(
    val id: String,
    val leagueId: String,
    val sport: Sport,
    val start: Long,
    val state: GameState,
    /** "67'", "Q3 4:12", "FT"; empty before the start. */
    val clock: String,
    val home: Side,
    val away: Side,
    /** Per-period scores (quarters, sets), home first; empty for football. */
    val periods: List<Pair<Int, Int>> = emptyList(),
    val events: List<GameEvent> = emptyList(),
    val tv: String? = null,
    /** The running period (quarter, set) while live, the last one after; 0 when unknown. */
    val period: Int = 0,
    /** True between periods: the [period] just ended and the next has not started. */
    val breakAfter: Boolean = false,
    /** Set when the game was postponed, cancelled or stopped; [state] is then POST but there is no result. */
    val off: Off? = null,
    /** Another source's score, home first, when it disagrees with this one. */
    val otherScore: Pair<Int, Int>? = null,
) {
    /** Nothing more will come from this game; a postponed or stopped one may still be played. */
    val over: Boolean get() = state == GameState.POST && (off == null || off == Off.CANCELLED)

    /** A finished game with a result. */
    val played: Boolean get() = state == GameState.POST && off == null

    fun has(teamId: String) = home.teamId == teamId || away.teamId == teamId
}

data class StandingRow(
    val rank: Int,
    val teamId: String,
    val name: String,
    val played: Int,
    /** Points, or wins-losses where the league counts those. */
    val points: String,
    val diff: String,
    val note: String?,
    /** The table it belongs to when a league has several (NBA conferences); null for one table. */
    val group: String? = null,
)

data class Standings(
    val leagueId: String,
    val rows: List<StandingRow>,
    val staleAtMs: Long? = null,
)

data class Team(
    val id: String,
    val name: String,
    val abbr: String,
    val leagueId: String,
)

/** One team statistic, home first (ESPN summary boxscore). */
data class StatLine(
    val label: String,
    val home: String,
    val away: String,
)

/** A team's line-up in one game: formation, the starters ("9 Name (F)") and who came on. */
data class Lineup(
    val team: String,
    val formation: String?,
    val starters: List<String>,
    val cameOn: List<String>,
    val ordered: Boolean = false,
)

/** A game's extra detail (Clavent request 2026-12-05): statistics, goals/cards/substitutions, line-ups. */
data class MatchSummary(
    val stats: List<StatLine> = emptyList(),
    val events: List<String> = emptyList(),
    val lineups: List<Lineup> = emptyList(),
)
