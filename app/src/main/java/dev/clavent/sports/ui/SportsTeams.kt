package dev.clavent.sports.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.sports.Board
import dev.clavent.sports.FavTeam
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.League
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.loadingBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun TeamsTab(
    hub: SportsHub,
    ask: SportsAsk,
    sport: Sport?,
    onSettings: () -> Unit,
    onOpen: (Game) -> Unit,
) {
    val teams = remember(ask, sport) { hub.favorites().filter { sport == null || hub.leagueById(it.leagueId)?.sport == sport } }
    var chosen by remember { mutableStateOf<FavTeam?>(null) }
    val team = chosen?.takeIf { it in teams } ?: teams.firstOrNull()
    if (team == null) {
        MoneyHeadline(stringResource(R.string.sports_said_none))
        MoneyText(stringResource(R.string.sports_teams_empty))
    } else {
        if (teams.size > 1) Chips(teams, team, { it.name }) { chosen = it }
        TeamGames(hub, ask, team, onOpen)
    }
    MoneyGo(stringResource(R.string.sports_team_add), Modifier.padding(top = Space.lg), onClick = onSettings)
}

@Composable
private fun TeamGames(
    hub: SportsHub,
    ask: SportsAsk,
    team: FavTeam,
    onOpen: (Game) -> Unit,
) {
    val league = hub.leagueById(team.leagueId)
    if (league == null || !hub.covers(league)) {
        MoneyHeadline(team.name)
        MoneyText(stringResource(R.string.sports_no_source))
        return
    }
    val today = hub.today()
    var tick by remember { mutableIntStateOf(0) }
    val board by produceState<Board?>(null, team, ask, tick) {
        value = null
        value = teamBoard(hub, team, league, today)
    }
    when (val list = board) {
        null -> loadingBlock()
        else -> TeamResults(hub, team, league, list, { tick++ }, onOpen)
    }
}

/**
 * The team page's read. It runs on [io], never on the main thread: the keyed source looks its host up before the
 * request, and Android stops that lookup on the main thread with NetworkOnMainThreadException, which crashed
 * "My teams". A read that still fails shows as the league's failed line with a retry instead of a crash.
 */
internal suspend fun teamBoard(
    hub: SportsHub,
    team: FavTeam,
    league: League,
    today: LocalDate,
    io: CoroutineDispatcher = Dispatchers.IO,
): Board =
    withContext(io) {
        runCatching {
            if (hub.prefs.espnCode(league) != null) {
                val season = hub.season(league, team.id)
                val recent = hub.gamesOf(listOf(league), today.minusDays(14), today.plusDays(14))
                val games = (recent.games + season.getOrNull().orEmpty()).filter { it.has(team.id) }.distinctBy { it.id }
                recent.copy(games = games.sortedBy { it.start })
            } else {
                hub.gamesOf(listOf(league), today)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            Board(games = emptyList(), failed = listOf(league))
        }
    }

/** How the team has been doing, what it plays next, what it played. */
@Composable
internal fun TeamResults(
    hub: SportsHub,
    team: FavTeam,
    league: League,
    list: Board,
    onRetry: () -> Unit = {},
    onOpen: (Game) -> Unit,
) {
    val games = list.games.filter { it.has(team.id) }
    val results = games.filter { it.state == GameState.POST }.asReversed()
    val scores = results.filter { it.played }.mapNotNull { it.scoreOf(team.id) }.take(FORM)
    MoneyHeadline(if (scores.isEmpty()) team.name else formSaid(scores))
    MoneyText(if (scores.isEmpty()) league.name else stringResource(R.string.sports_team_in, team.name, league.name))
    ReadNotes(hub, list, onRetry)
    if (games.isEmpty() && list.failed.isEmpty()) MoneyText(stringResource(R.string.sports_season_missing), Modifier.padding(top = Space.md))
    if (scores.size > 1) FormStrip(scores)
    games.filter { it.state == GameState.LIVE }.forEach { LiveGame(hub, it, onOpen) }
    val next = games.filter { it.state == GameState.PRE }.take(3)
    if (next.isNotEmpty()) MoneySection(stringResource(R.string.sports_ahead)) { GameLines(hub, next, league = false, dated = true, onOpen = onOpen) }
    if (results.isEmpty()) return
    var all by remember(team.id) { mutableStateOf(false) }
    MoneySection(stringResource(R.string.sports_recent)) {
        GameLines(hub, if (all) results else results.take(SHOWN), league = false, dated = true, onOpen = onOpen)
        if (!all && results.size > SHOWN) MoneyGo(stringResource(R.string.sports_all_results, results.size), Modifier) { all = true }
    }
}

private const val FORM = 5
private const val SHOWN = 6

private fun Game.scoreOf(teamId: String): Pair<Int, Int>? {
    val a = home.score ?: return null
    val b = away.score ?: return null
    return if (home.teamId == teamId) a to b else b to a
}

@Composable
private fun formSaid(scores: List<Pair<Int, Int>>): String {
    val (won, drawn, lost) = form(scores)
    return if (drawn == 0) stringResource(R.string.sports_form_two, scores.size, won, lost) else stringResource(R.string.sports_form, scores.size, won, drawn, lost)
}

/** The last scores, the oldest first. */
@Composable
private fun FormStrip(scores: List<Pair<Int, Int>>) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        scores.asReversed().forEach { (a, b) ->
            val tone =
                when {
                    a > b -> c.accentText
                    a < b -> c.error
                    else -> c.labelSecondary
                }
            Text(
                "$a–$b",
                Modifier.weight(1f).clip(Radius.sm).background(tone.copy(alpha = .12f)).padding(vertical = Space.sm),
                style = MaterialTheme.typography.labelLarge,
                color = tone,
                textAlign = TextAlign.Center,
            )
        }
    }
}
