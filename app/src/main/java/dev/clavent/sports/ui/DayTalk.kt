package dev.clavent.sports.ui

import dev.clavent.sports.EventKind
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Side

/** What a day of games comes to, for the page's one sentence. */
internal sealed interface DayTalk {
    /** The followed team's game with a score: [mine]–[other], from the team's side. */
    data class Score(
        val team: String,
        val mine: Int,
        val other: Int,
        val over: Boolean,
    ) : DayTalk

    data class Plays(
        val team: String,
        val start: Long,
    ) : DayTalk

    data class Live(
        val games: Int,
    ) : DayTalk

    data class Some(
        val games: Int,
    ) : DayTalk

    data object None : DayTalk
}

/** The followed team comes first: its running game, then the one it will play, then the one it played. */
internal fun dayTalk(
    games: List<Game>,
    mySide: (Game) -> Side?,
): DayTalk {
    val mine = games.mapNotNull { g -> mySide(g)?.let { g to it } }
    val live = games.count { it.state == GameState.LIVE }
    return mine.firstNotNullOfOrNull { (g, side) -> scoreTalk(g, side).takeIf { g.state == GameState.LIVE } }
        ?: mine.filter { it.first.state == GameState.PRE }.minByOrNull { it.first.start }?.let { (g, side) -> DayTalk.Plays(side.name, g.start) }
        ?: mine.sortedByDescending { it.first.start }.firstNotNullOfOrNull { (g, side) -> scoreTalk(g, side).takeIf { g.state == GameState.POST } }
        ?: when {
            live > 0 -> DayTalk.Live(live)
            games.isNotEmpty() -> DayTalk.Some(games.size)
            else -> DayTalk.None
        }
}

private fun scoreTalk(
    g: Game,
    side: Side,
): DayTalk.Score? {
    if (g.off != null) return null
    val other = if (side.teamId == g.home.teamId) g.away else g.home
    val a = side.score ?: return null
    val b = other.score ?: return null
    // A level score that penalties decided says nothing about who went through.
    if (g.state == GameState.POST && a == b && g.clock.contains("pen", ignoreCase = true)) return null
    return DayTalk.Score(side.name, a, b, over = g.state == GameState.POST)
}

/** How the team did in [scores], its own goals first: won, drawn, lost. */
internal fun form(scores: List<Pair<Int, Int>>): Triple<Int, Int, Int> = Triple(scores.count { it.first > it.second }, scores.count { it.first == it.second }, scores.count { it.first < it.second })

/** A side's goals by player, in the order they first scored: "S. Demir 12′, 58′". A goal without a name keeps its minute. */
internal fun scorers(
    g: Game,
    side: Side,
): List<String> =
    g.events
        .filter { it.kind == EventKind.GOAL && it.teamId == side.teamId }
        .groupBy { it.player.orEmpty() }
        .map { (player, goals) -> (player + " " + goals.joinToString(", ") { it.clock }).trim() }
        .filter { it.isNotEmpty() }
