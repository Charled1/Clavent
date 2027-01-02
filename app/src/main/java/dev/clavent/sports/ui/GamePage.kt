package dev.clavent.sports.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneySection
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.MatchSummary
import dev.clavent.sports.Moment
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.ui.FormBody
import dev.clavent.ui.FormWindow
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One game on its own page; it reads itself again while it is played. */
@Composable
internal fun GamePage(
    hub: SportsHub,
    g: Game,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
) {
    var tab by rememberSaveable(g.id) { mutableIntStateOf(0) }
    var tick by remember(g.id) { mutableIntStateOf(0) }
    var stale by remember(g.id) { mutableStateOf<Long?>(null) }
    val current by produceState(g, g.id, tick) {
        if (tick > 0) {
            val league = hub.leagueById(g.leagueId) ?: return@produceState
            val board = withContext(Dispatchers.IO) { runCatching { hub.gamesOf(listOf(league), dateOf(hub, g)) }.getOrNull() } ?: return@produceState
            stale = board.staleAtMs
            board.games.firstOrNull { it.id == g.id }?.let { now ->
                // Read from one league alone the other source is not asked; its word stands while the score does.
                val same = now.home.score == value.home.score && now.away.score == value.away.score
                value = if (same) now.copy(otherScore = value.otherScore) else now
            }
        }
    }
    LiveRefresh(hub, listOf(current)) { tick++ }
    val summary by produceState<MatchSummary?>(null, g.id, tick, tab) {
        val league = hub.leagueById(g.leagueId) ?: return@produceState
        if (hub.prefs.espnCode(league) != null || (tab != 0 && tick == 0)) {
            withContext(Dispatchers.IO) { runCatching { hub.summary(current).getOrNull() }.getOrNull() }?.let { value = it }
        }
    }
    val prompt = stringResource(R.string.sports_ask_prompt, g.home.name, g.away.name)
    FormWindow(onBack) {
        FormBody(hub.leagueName(current.leagueId), onBack) {
            stale?.let { Stale(hub, it) }
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                MatchBody(current, whenOf(hub, current), summary, tab) { tab = it }
            }
            if (!current.over) Watching(hub, current)
            CpButton(stringResource(R.string.sports_ask), {
                onBack()
                onAsk(prompt)
            }, Modifier.padding(top = Space.xl), primary = false)
        }
    }
}

/** The day and the hour before it starts, the clock while it is played, the day after. */
@Composable
private fun whenOf(
    hub: SportsHub,
    g: Game,
): String = if (g.state == GameState.LIVE) clockOf(hub, g) else dayOf(hub, g) + ", " + clockOf(hub, g)

/** Which moments of this game are told. */
@Composable
private fun Watching(
    hub: SportsHub,
    g: Game,
) {
    val version by hub.prefs.version.collectAsState()
    val moments = remember(version) { hub.prefs.moments(g.id) }
    MoneySection(stringResource(R.string.sports_watch_title)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Moment.entries.filter { it == Moment.FINAL || g.sport == Sport.FOOTBALL }.forEach { moment ->
                val on = moment in moments
                CpFilterChip(on, { hub.prefs.watchMoments(g.id, if (on) moments - moment else moments + moment, g.leagueId) }, stringResource(momentName(moment)), multi = true)
            }
        }
    }
}

private fun momentName(m: Moment) =
    when (m) {
        Moment.GOAL -> R.string.sports_watch_goal
        Moment.RED -> R.string.sports_watch_card
        Moment.HALF -> R.string.sports_watch_half
        Moment.FINAL -> R.string.sports_watch_full
    }
