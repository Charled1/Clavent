package dev.clavent.sports.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyText
import dev.clavent.sports.Board
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsView
import dev.clavent.sports.Standings
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.page
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** ADR-0104: a day of games, the standings and the followed teams; a game opens on its own page. */
@Composable
fun SportsScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onAsk: (String) -> Unit,
    onOpenApiKeys: () -> Unit = {},
) {
    val hub = app.sports
    val version by hub.prefs.version.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<Game?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(R.string.sports_title),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
            actions = {
                CpIconButton(CpIcons.Refresh, stringResource(R.string.sports_refresh), {
                    scope.launch {
                        hub.clear()
                        reload++
                    }
                })
                CpIconButton(CpIcons.Sliders, stringResource(R.string.sports_open_settings), onOpenSettings)
            },
        )
        SportTabs(listOf(R.string.sports_today, R.string.sports_tab_table, R.string.sports_teams_title).map { stringResource(it) }, tab) { tab = it }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(top = Space.sm, bottom = Space.xxl)) {
            SportsBody(hub, SportsAsk(version, reload), tab, onOpenSettings, onOpenApiKeys) { open = it }
        }
    }
    open?.let { g -> GamePage(hub, g, { open = null }, onAsk) }
}

/** What makes a tab read again: a changed setting, the refresh button. */
internal data class SportsAsk(
    val version: Int,
    val reload: Int,
)

@Composable
private fun SportsBody(
    hub: SportsHub,
    ask: SportsAsk,
    tab: Int,
    onOpenSettings: () -> Unit,
    onOpenApiKeys: () -> Unit,
    onOpen: (Game) -> Unit,
) {
    var sportKey by rememberSaveable { mutableStateOf<String?>(null) }
    val visible = remember(ask) { hub.prefs.visibleSports() }
    val sport = Sport.byKey(sportKey)?.takeIf { it in visible && SportsView.showPicker(visible) }
    val keyMissing =
        remember(ask) {
            !hub.prefs.personal && !hub.liveFootballKeyPresent() && visible.none { s -> hub.mappings().any { it.sport == s.key } }
        }
    when {
        visible.isEmpty() -> {
            MoneyHeadline(stringResource(R.string.sports_all_off))
            MoneyGo(stringResource(R.string.sports_open_settings), Modifier, onClick = onOpenSettings)
        }
        keyMissing -> NoSource(onOpenApiKeys)
        visible.none { hub.sportCovered(it) } -> MoneyHeadline(stringResource(R.string.sports_no_source))
        else -> {
            if (SportsView.showPicker(visible)) SportPick(visible, sport) { sportKey = it?.key }
            when {
                sport != null && !hub.sportCovered(sport) -> MoneyHeadline(stringResource(R.string.sports_no_source))
                tab == 0 -> DayTab(hub, ask, sport, onOpen)
                tab == 1 -> TableTab(hub, ask, sport)
                else -> TeamsTab(hub, ask, sport, onOpenSettings, onOpen)
            }
        }
    }
}

/** No key yet: say what is missing and the two ways to a source, instead of a blank page. */
@Composable
internal fun NoSource(onOpenApiKeys: () -> Unit) {
    MoneyHeadline(stringResource(R.string.sports_no_reader))
    MoneyText(stringResource(R.string.sports_no_key_agent_hint))
    MoneyText(stringResource(R.string.sports_no_key), Modifier.padding(top = Space.sm))
    MoneyGo(stringResource(R.string.sports_no_key_button), Modifier, onClick = onOpenApiKeys)
}

/** Every switched-on sport, or all of them together. */
@Composable
internal fun SportPick(
    visible: List<Sport>,
    sport: Sport?,
    onPick: (Sport?) -> Unit,
) = Chips(listOf<Sport?>(null) + visible, sport, { stringResource(if (it == null) R.string.sports_tab_all else sportName(it)) }, onPick)

/** P0-12: games are Content; nothing read because every league failed is Error (retry); otherwise Empty. */
internal fun boardState(
    board: Board,
    games: List<Game>,
): UiState<List<Game>> =
    when {
        games.isNotEmpty() -> UiState.Content(games)
        board.games.isEmpty() && board.failed.isNotEmpty() -> UiState.Error()
        else -> UiState.Empty
    }

/** P0-12: not loaded yet is Loading; a failed read is Error; a table without rows is Empty. */
internal fun tableState(table: Result<Standings>?): UiState<Standings> =
    when {
        table == null -> UiState.Loading
        table.isFailure -> UiState.Error(table.exceptionOrNull())
        else -> UiState.fromResult(table) { it.rows.isEmpty() }
    }

/** Re-reads while a game on screen is live, paced by the source's remaining daily budget;
 * a spent budget (null interval) stops automatic polling and keeps the cached board. */
@Composable
internal fun LiveRefresh(
    hub: SportsHub,
    games: List<Game>?,
    onTick: () -> Unit,
) {
    val list = games.orEmpty()
    val live = list.any { it.state == GameState.LIVE }
    val interval = hub.liveIntervalMs(list, SportsHub.LIVE_TTL)
    LaunchedEffect(live, interval) {
        while (live && interval != null) {
            delay(interval)
            onTick()
        }
    }
}

@Composable
internal fun <T> Chips(
    items: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        items.forEach { item -> CpFilterChip(item == selected, { onPick(item) }, label(item)) }
    }
}
