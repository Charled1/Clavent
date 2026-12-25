package dev.clavent.sports.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.sports.Board
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.League
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsView
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.loadingBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** One day: what it comes to, then its games; the followed leagues, or all of them when asked. */
@Composable
internal fun DayTab(
    hub: SportsHub,
    ask: SportsAsk,
    sport: Sport?,
    onOpen: (Game) -> Unit,
) {
    var tick by remember { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    var epochDay by rememberSaveable { mutableLongStateOf(hub.today().toEpochDay()) }
    val day = LocalDate.ofEpochDay(epochDay)
    val leagues = remember(ask, all) { if (all) hub.visibleLeagues() else hub.boardLeagues() }
    val wanted = leagues.filter { !all || sport == null || it.sport == sport }
    DayStrip(hub.today(), day) { epochDay = it.toEpochDay() }
    var shown by remember { mutableStateOf<Any?>(null) }
    val board by produceState<UiState<Board>>(UiState.Loading, ask, tick, wanted, epochDay) {
        // A live re-read keeps the games on screen; only another page starts from an empty one.
        val page = wanted to epochDay
        if (shown != page || value !is UiState.Content) value = UiState.Loading
        shown = page
        value = withContext(Dispatchers.IO) { runCatching { UiState.Content(hub.gamesOf(wanted, day)) }.getOrElse { UiState.Error(it) } }
    }
    LiveRefresh(hub, (board as? UiState.Content)?.value?.games) { tick++ }
    when (val s = board) {
        UiState.Loading, UiState.Empty -> loadingBlock()
        is UiState.Error -> errorState(stringResource(R.string.sports_load_failed), { tick++ }, stringResource(R.string.sports_retry))
        is UiState.Content -> DayContent(hub, s.value, sport, day == hub.today(), wanted.takeIf { all }, { tick++ }, onOpen, day)
    }
    MoneyGo(stringResource(if (all) R.string.sports_only_followed else R.string.sports_more_leagues), Modifier.padding(top = Space.md)) { all = !all }
}

/** The day's games; [byLeague] lists them under each league instead of by how they stand. */
@Composable
internal fun DayContent(
    hub: SportsHub,
    board: Board,
    sport: Sport?,
    today: Boolean,
    byLeague: List<League>?,
    onRetry: () -> Unit,
    onOpen: (Game) -> Unit,
    day: LocalDate? = null,
) {
    val games = board.games.filter { sport == null || it.sport == sport }
    if (boardState(board, games) is UiState.Error) {
        errorState(stringResource(R.string.sports_failed, board.failed.joinToString(", ") { it.name }), onRetry, stringResource(R.string.sports_retry))
        return
    }
    MoneyHeadline(daySaid(hub, dayTalk(games, hub::mySide), today, board.failed.isNotEmpty()))
    ReadNotes(hub, board, onRetry)
    if (byLeague != null) {
        byLeague.forEach { l ->
            val list = games.filter { it.leagueId == l.id }
            if (list.isNotEmpty()) MoneySection(l.name) { GameLines(hub, list, league = false, day = day, onOpen = onOpen) }
        }
        return
    }
    if (games.isEmpty()) MoneyText(stringResource(R.string.sports_empty_follow))
    val (live, rest) = games.partition { it.state == GameState.LIVE }
    live.forEach { LiveGame(hub, it, onOpen) }
    SportsView.sections(rest, hub::isFavorite).forEach { (section, list) ->
        MoneySection(stringResource(sectionTitle(section))) { GameLines(hub, list, day = day, onOpen = onOpen) }
    }
}

/** The followed team's side in this game, if it plays here. */
internal fun SportsHub.mySide(g: Game): Side? {
    if (!isFavorite(g)) return null
    val ids = prefs.teams(g.sport).map { it.id }
    return listOf(g.home, g.away).firstOrNull { it.teamId in ids }
}

@Composable
private fun daySaid(
    hub: SportsHub,
    talk: DayTalk,
    today: Boolean,
    partly: Boolean,
): String =
    when (talk) {
        is DayTalk.Score -> stringResource(scoreWord(talk), talk.team, "${talk.mine}–${talk.other}")
        is DayTalk.Plays -> stringResource(if (today) R.string.sports_plays_today else R.string.sports_plays_then, talk.team, hourOf(hub, talk.start))
        is DayTalk.Live -> pluralStringResource(R.plurals.sports_live_now, talk.games, talk.games)
        is DayTalk.Some -> pluralStringResource(R.plurals.sports_games_day, talk.games, talk.games)
        DayTalk.None ->
            stringResource(
                when {
                    partly -> R.string.sports_none_read
                    today -> R.string.sports_none_today
                    else -> R.string.sports_empty_all
                },
            )
    }

private fun scoreWord(s: DayTalk.Score): Int =
    when {
        s.mine > s.other -> if (s.over) R.string.sports_won else R.string.sports_ahead_now
        s.mine < s.other -> if (s.over) R.string.sports_lost else R.string.sports_behind_now
        else -> if (s.over) R.string.sports_drew else R.string.sports_level_now
    }

private fun sectionTitle(s: SportsView.Section) =
    when (s) {
        SportsView.Section.FAVORITE -> R.string.sports_section_favorite
        SportsView.Section.LIVE -> R.string.sports_section_live
        SportsView.Section.COMING -> R.string.sports_section_coming
        SportsView.Section.DONE -> R.string.sports_section_done
    }
