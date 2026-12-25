package dev.clavent.sports.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.sports.Board
import dev.clavent.sports.FavTeam
import dev.clavent.sports.EventKind
import dev.clavent.sports.Moment
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.League
import dev.clavent.sports.LeagueRules
import dev.clavent.sports.Leagues
import dev.clavent.sports.project
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsView
import dev.clavent.sports.Standings
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.SectionHeader
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.emptyState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

/**
 * ADR-0104: Today (followed or all leagues), standings, teams and the match sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    var sportKey by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val visible = remember(version) { hub.prefs.visibleSports() }
    val sport = Sport.byKey(sportKey)?.takeIf { it in visible && SportsView.showPicker(visible) }
    val keyMissing =
        remember(version, reload) {
            !hub.prefs.personal && !hub.liveFootballKeyPresent() && visible.none { sport -> hub.mappings().any { it.sport == sport.key } }
        }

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
        segmentedTabs(tab) { tab = it }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            if (visible.isEmpty()) {
                Note(stringResource(R.string.sports_all_off))
            } else if (keyMissing) {
                NoKeyCard(onOpenApiKeys)
            } else if (visible.none { hub.sportCovered(it) }) {
                Note(stringResource(R.string.sports_no_source))
            } else {
                if (SportsView.showPicker(visible)) {
                    sportPills(visible, sport) { sportKey = it?.key }
                }
                if (sport != null && !hub.sportCovered(sport)) {
                    Note(stringResource(R.string.sports_no_source))
                } else {
                    when (tab) {
                        0 -> {
                            var all by rememberSaveable { mutableStateOf(false) }
                            Chips(listOf(false, true), all, {
                                stringResource(if (it) R.string.sports_more_leagues else R.string.sports_tab_follow)
                            }) { all = it }
                            if (all) AllTab(hub, version, reload, sport) { open = it }
                            else FollowTab(hub, version, reload, sport) { open = it }
                        }
                        1 -> TableTab(hub, version, reload, sport)
                        else -> TeamsTab(hub, version, reload, sport, onOpenSettings) { open = it }
                    }
                }
            }
            sportsSettingsCard(onOpenSettings)
        }
    }
    open?.let { g -> GameSheet(hub, g, { open = null }, onAsk) }
}

/** No BYOK key yet: say what is missing and offer the way to add it, instead of a silent blank. */
@Composable
private fun NoKeyCard(onOpenApiKeys: () -> Unit) {
    GroupCard {
        RowText(
            stringResource(R.string.sports_no_key),
            stringResource(R.string.sports_no_key_agent_hint),
            Modifier.padding(horizontal = Space.lg, vertical = Space.md),
        )
        RowDivider()
        ActionRow(stringResource(R.string.sports_no_key_button), CpIcons.Lock, onClick = onOpenApiKeys)
    }
}

/** The "Sports settings" row that closes every Sports tab. */
@Composable
private fun sportsSettingsCard(onOpenSettings: () -> Unit) {
    GroupCard(Modifier.padding(top = Space.md)) {
        SettingsRow(
            stringResource(R.string.sports_open_settings),
            icon = CpIcons.Sliders,
            divider = false,
            onClick = onOpenSettings,
        )
    }
}

/** Flexible tab labels wrap on narrow screens. */
@Composable
internal fun segmentedTabs(
    tab: Int,
    onPick: (Int) -> Unit,
) {
    val labels = listOf(R.string.sports_today, R.string.sports_tab_table, R.string.sports_teams_title)
    SportTabs(labels.map { stringResource(it) }, tab, onPick)
}

/** 2.0 sport pills (Stitch 16): every switched-on sport, then "All" trailing so the unfiltered view stays reachable. */
@Composable
internal fun sportPills(
    visible: List<Sport>,
    sport: Sport?,
    onPick: (Sport?) -> Unit,
) {
    val items: List<Sport?> = visible.map { it } + listOf(null)
    Chips(items, sport, {
        if (it == null) {
            stringResource(R.string.sports_tab_all)
        } else {
            stringResource(sportName(it))
        }
    }) { onPick(it) }
}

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
private fun LiveRefresh(hub: SportsHub, games: List<Game>?, onTick: () -> Unit) {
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
private fun FollowTab(
    hub: SportsHub,
    version: Int,
    reload: Int,
    sport: Sport?,
    onOpen: (Game) -> Unit,
) {
    var tick by remember { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableLongStateOf(hub.today().toEpochDay()) }
    val day = LocalDate.ofEpochDay(selected)
    DayStrip(hub.today(), day) { selected = it.toEpochDay() }
    var shown by remember { mutableStateOf<Long?>(null) }
    val board by produceState<UiState<Board>>(UiState.Loading, version, reload, tick, selected) {
        // A live re-read keeps the games on screen; only another day starts from an empty page.
        if (shown != selected || value !is UiState.Content) value = UiState.Loading
        shown = selected
        value =
            withContext(Dispatchers.IO) {
                runCatching { UiState.Content(hub.board(day)) }.getOrElse { UiState.Error(it) }
            }
    }
    LiveRefresh(hub, (board as? UiState.Content)?.value?.games) { tick++ }
    when (val s = board) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> Note(stringResource(R.string.sports_empty_follow))
        is UiState.Error ->
            errorState(
                stringResource(R.string.sports_load_failed),
                { tick++ },
                stringResource(R.string.sports_retry),
            )
        is UiState.Content -> followContent(hub, s.value, sport, { tick++ }, onOpen)
    }
}

/** The followed games themselves; [FollowTab] owns the board's Loading/Error states. */
@Composable
internal fun followContent(
    hub: SportsHub,
    board: Board,
    sport: Sport?,
    onRetry: () -> Unit,
    onOpen: (Game) -> Unit,
) {
    val games = board.games.filter { sport == null || it.sport == sport }
    when (boardState(board, games)) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> {
            Failed(hub, board, onRetry)
            Note(stringResource(R.string.sports_empty_follow))
        }
        is UiState.Error ->
            errorState(
                stringResource(
                    R.string.sports_failed,
                    board.failed.joinToString(", ") {
                        it.name
                    },
                ),
                onRetry,
                stringResource(R.string.sports_retry),
            )
        is UiState.Content -> {
            Failed(hub, board, onRetry)
            val heroIds = liveHeroIds(games)
            if (heroIds.isNotEmpty()) {
                SectionHeader(stringResource(sectionTitle(SportsView.Section.LIVE)))
                games.filter { it.id in heroIds }.forEach { g -> liveHero(hub, g, onOpen) }
            }
            val rest = games.filter { it.id !in heroIds }
            var chipsShown = false
            SportsView.sections(rest, hub::isFavorite).forEach { (section, list) ->
                Group(stringResource(sectionTitle(section))) {
                    if (section == SportsView.Section.COMING) {
                        comingRows(hub, list, onOpen)
                    } else {
                        GameRows(hub, list, onOpen)
                    }
                }
                if (section == SportsView.Section.COMING) {
                    followedTeamsRow(hub, sport)
                    chipsShown = true
                }
            }
            if (!chipsShown) followedTeamsRow(hub, sport)
        }
    }
}

@Composable
private fun AllTab(
    hub: SportsHub,
    version: Int,
    reload: Int,
    sport: Sport?,
    onOpen: (Game) -> Unit,
) {
    var epochDay by rememberSaveable { mutableLongStateOf(hub.today().toEpochDay()) }
    val day = LocalDate.ofEpochDay(epochDay)
    var tick by remember { mutableIntStateOf(0) }
    val all = remember(version, sport) { hub.visibleLeagues().filter { sport == null || it.sport == sport } }
    val leagues = remember(all) { all }
    var shown by remember { mutableStateOf<Any?>(null) }
    val board by produceState<UiState<Board>>(UiState.Loading, leagues, epochDay, reload, tick) {
        val page = leagues to epochDay
        if (shown != page || value !is UiState.Content) value = UiState.Loading
        shown = page
        value =
            withContext(Dispatchers.IO) {
                runCatching { UiState.Content(hub.gamesOf(leagues, day)) }.getOrElse { UiState.Error(it) }
            }
    }
    LiveRefresh(hub, (board as? UiState.Content)?.value?.games) { tick++ }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CpIconButton(CpIcons.ChevronRight, stringResource(R.string.sports_day_prev), { epochDay-- }, Modifier.rotate(180f))
        Text(
            if (day == hub.today()) {
                stringResource(
                    R.string.sports_today,
                )
            } else {
                day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            },
            Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleSmall,
            color = Cp.colors.labelPrimary,
        )
        CpIconButton(CpIcons.ChevronRight, stringResource(R.string.sports_day_next), { epochDay++ })
    }
    when (val s = board) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> Note(stringResource(R.string.sports_empty_all))
        is UiState.Error ->
            errorState(
                stringResource(R.string.sports_load_failed),
                { tick++ },
                stringResource(R.string.sports_retry),
            )
        is UiState.Content -> allContent(hub, s.value, leagues, { tick++ }, onOpen)
    }
}

/** One day's games by league; [AllTab] owns the board's Loading/Error states. */
@Composable
private fun allContent(
    hub: SportsHub,
    board: Board,
    leagues: List<League>,
    onRetry: () -> Unit,
    onOpen: (Game) -> Unit,
) {
    when (boardState(board, board.games)) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> Note(stringResource(R.string.sports_empty_all))
        is UiState.Error ->
            errorState(
                stringResource(
                    R.string.sports_failed,
                    board.failed.joinToString(", ") {
                        it.name
                    },
                ),
                onRetry,
                stringResource(R.string.sports_retry),
            )
        is UiState.Content -> {
            Failed(hub, board, onRetry)
            leagues.forEach { l ->
                val list = board.games.filter { it.leagueId == l.id }
                if (list.isNotEmpty()) {
                    Group(l.name) { GameRows(hub, list, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun TeamsTab(
    hub: SportsHub,
    version: Int,
    reload: Int,
    sport: Sport?,
    onSettings: () -> Unit,
    onOpen: (Game) -> Unit,
) {
    val teams = remember(version, sport) { hub.favorites().filter { sport == null || hub.leagueById(it.leagueId)?.sport == sport } }
    var chosen by remember { mutableStateOf<FavTeam?>(null) }
    val team = chosen?.takeIf { it in teams } ?: teams.firstOrNull()
    if (team == null) {
        Note(stringResource(R.string.sports_teams_empty))
        CpButton(stringResource(R.string.sports_team_add), onSettings)
        return
    }
    Chips(teams, team, { it.name }) { chosen = it }
    val league = hub.leagueById(team.leagueId) ?: return
    if (!hub.covers(league)) {
        Note(stringResource(R.string.sports_no_source))
        return
    }
    val today = hub.today()
    var tick by remember { mutableIntStateOf(0) }
    val board by produceState<Board?>(null, team, reload, version, tick) {
        value = null
        value = teamBoard(hub, team, league, today)
    }
    val list = board
    if (list == null) {
        loadingBlock()
    } else {
        TeamResults(hub, team, league, list, { tick++ }, onOpen)
    }
    CpButton(stringResource(R.string.sports_team_add), onSettings, primary = false)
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

@Composable
internal fun TeamResults(
    hub: SportsHub,
    team: FavTeam,
    league: League,
    list: Board,
    onRetry: () -> Unit = {},
    onOpen: (Game) -> Unit,
) {
    Failed(hub, list, onRetry)
    val games = list.games.filter { it.has(team.id) }
    Text(team.name, style = MaterialTheme.typography.headlineSmall, color = Cp.colors.labelPrimary)
    Text(league.name, color = Cp.colors.labelSecondary)
    if (games.isEmpty() && list.failed.isEmpty()) Note(stringResource(R.string.sports_season_missing))
    games.filter { it.state == GameState.LIVE }.forEach { liveHero(hub, it, onOpen) }
    val next = games.filter { it.state == GameState.PRE }.take(3)
    if (next.isNotEmpty()) Group(stringResource(R.string.sports_ahead)) { comingRows(hub, next, onOpen) }
    val results = games.filter { it.state == GameState.POST }.asReversed()
    if (results.isNotEmpty()) {
        TeamForm(team, results.take(5))
        Group(stringResource(R.string.sports_recent)) {
            results.forEach { game ->
                val date = Instant.ofEpochMilli(game.start).atZone(hub.zone).toLocalDate()
                Text(date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)), Modifier.padding(start = Space.lg, top = Space.sm), style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelSecondary)
                GameRow(hub, game) { onOpen(game) }
            }
        }
    }
}

@Composable
private fun TeamForm(team: FavTeam, games: List<Game>) {
    val c = Cp.colors
    val scores = games.mapNotNull { game ->
        val home = game.home.score ?: return@mapNotNull null
        val away = game.away.score ?: return@mapNotNull null
        if (game.home.teamId == team.id) home to away else away to home
    }
    if (scores.isEmpty()) return
    Text(stringResource(R.string.sports_recent_form), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        scores.asReversed().forEach { (a, b) ->
            val tone = when {
                a > b -> c.accentText
                a < b -> c.error
                else -> c.labelSecondary
            }
            Text("$a–$b", Modifier.weight(1f).clip(Radius.sm).background(tone.copy(alpha = .12f)).padding(vertical = Space.sm), style = MaterialTheme.typography.labelLarge, color = tone, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TableTab(
    hub: SportsHub,
    version: Int,
    reload: Int,
    sport: Sport?,
) {
    val leagues = remember(version, sport) { hub.visibleLeagues().filter { sport == null || it.sport == sport } }
    val first = remember(version, sport) { hub.boardLeagues().firstOrNull { sport == null || it.sport == sport } ?: leagues.firstOrNull() }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val league = leagues.firstOrNull { it.id == picked } ?: first
    if (league == null) {
        emptyState(stringResource(R.string.sports_no_league))
        return
    }
    Chips(leagues, league, { it.name }) { picked = it.id }
    var tick by remember { mutableIntStateOf(0) }
    val table by produceState<UiState<Standings>>(UiState.Loading, league, reload, tick) {
        value = UiState.Loading
        value = withContext(Dispatchers.IO) { tableState(runCatching { hub.standings(league).getOrThrow() }) }
    }
    when (val s = table) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> emptyState(stringResource(R.string.sports_table_empty))
        is UiState.Error ->
            errorState(
                stringResource(R.string.sports_table_failed),
                { tick++ },
                stringResource(R.string.sports_retry),
            )
        is UiState.Content -> tableContent(hub, league, s.value)
    }
}

/** The standings rows themselves; [TableTab] owns the read's Loading/Empty/Error states. */
@Composable
internal fun tableContent(
    hub: SportsHub,
    league: League,
    standings: Standings,
) {
    val fav = hub.prefs.teams(league.sport).map { it.id }
    standings.staleAtMs?.let { time ->
        val at = DateTimeFormatter.ofPattern("dd MMM HH:mm").withZone(hub.zone).format(Instant.ofEpochMilli(time))
        Note(stringResource(R.string.sports_feed_stale, at), warn = true)
    }
    val rules = hub.prefs.rules(league.id)
    if (league.sport == Sport.FOOTBALL) {
        Scenario(standings, fav, rules) { hub.prefs.setRules(league.id, it) }
    }
    val pointsLabel = stringResource(if (league.sport == Sport.BASKETBALL) R.string.sports_table_record else R.string.sports_table_points)
    standings.rows.groupBy { it.group }.forEach { (group, part) ->
        Group(group) {
            TableLine(
                "#",
                "",
                stringResource(R.string.sports_table_played),
                stringResource(R.string.sports_table_diff),
                pointsLabel,
                head = true,
            )
            part.forEach { r ->
                if (rules?.relegate == r.rank) HorizontalDivider(color = Cp.colors.error)
                TableLine(
                    r.rank.toString(),
                    r.name,
                    r.played.toString(),
                    r.diff,
                    r.points,
                    mine = r.teamId in fav,
                    note = r.note,
                )
                if (rules?.qualify == r.rank) HorizontalDivider(color = Cp.colors.accent)
            }
        }
    }
}

@Composable
private fun Scenario(
    standings: Standings,
    favorites: List<String>,
    rules: LeagueRules?,
    save: (LeagueRules?) -> Unit,
) {
    var edit by remember(standings.leagueId) { mutableStateOf(false) }
    val teams = standings.rows.filter { it.teamId in favorites }
    var team by remember(teams) { mutableStateOf(teams.firstOrNull()) }
    var outcome by remember(team, rules) { mutableIntStateOf(0) }
    val selected = team
    val c = Cp.colors
    if (selected != null && rules != null) {
        if (teams.size > 1) Chips(teams, selected, { it.name }) { team = it }
        val labels = listOf(R.string.sports_scenario_now, R.string.sports_scenario_win, R.string.sports_scenario_draw, R.string.sports_scenario_loss)
        val projection = standings.project(selected.teamId, rules, outcome)
        val title = when {
            outcome == 0 -> stringResource(R.string.sports_scenario_rank, selected.name, selected.rank.toString(), selected.points)
            projection != null -> stringResource(R.string.sports_scenario_rank, selected.name, projection.rank, projection.points.toString())
            else -> stringResource(R.string.sports_unavailable)
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, color = c.labelPrimary)
        Text(stringResource(R.string.sports_what_if), color = c.labelSecondary)
        Chips(labels.indices.toList(), outcome, { stringResource(labels[it]) }) { outcome = it }
        if (outcome != 0) Text(stringResource(R.string.sports_scenario_note), color = c.labelSecondary, style = MaterialTheme.typography.bodySmall)
    }
    val status = if (rules == null) stringResource(R.string.sports_rule_none) else stringResource(R.string.sports_rule_label, rules.win, rules.draw, rules.loss)
    SettingsRow(stringResource(R.string.sports_stand_rules), status = status) { edit = true }
    if (edit) RuleDialog(rules, { edit = false }) { save(it) }
}

@Composable
private fun RuleDialog(rules: LeagueRules?, close: () -> Unit, save: (LeagueRules?) -> Unit) {
    val labels = listOf(R.string.sports_rule_win, R.string.sports_rule_draw, R.string.sports_rule_loss, R.string.sports_rule_top, R.string.sports_rule_bottom)
    var values by remember { mutableStateOf(listOf(rules?.win, rules?.draw, rules?.loss, rules?.qualify, rules?.relegate).map { it?.toString().orEmpty() }) }
    val numbers = values.map { it.toIntOrNull() }
    val draft = LeagueRules(numbers[0] ?: -1, numbers[1] ?: -1, numbers[2] ?: -1, numbers[3], numbers[4])
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.sports_rule_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(stringResource(R.string.sports_rule_opt))
                labels.forEachIndexed { index, label ->
                    OutlinedTextField(values[index], { input ->
                        if (input.length <= 2 && input.all(Char::isDigit)) values = values.toMutableList().also { it[index] = input }
                    }, label = { Text(stringResource(label)) }, singleLine = true)
                }
                if (rules != null) TextButton({ save(null); close() }) { Text(stringResource(R.string.sports_rule_clear)) }
            }
        },
        confirmButton = { TextButton({ save(draft); close() }, enabled = draft.valid()) { Text(stringResource(R.string.sports_feed_save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.dialog_close)) } },
    )
}

@Composable
private fun TableLine(
    rank: String,
    name: String,
    played: String,
    diff: String,
    points: String,
    head: Boolean = false,
    mine: Boolean = false,
    note: String? = null,
) {
    val c = Cp.colors
    val tone = if (head) c.labelTertiary else c.labelPrimary
    val rankTone = if (!head && rank == "1") c.accentText else tone
    val weight = if (mine || head) FontWeight.SemiBold else FontWeight.Normal
    val style = if (head) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium
    Row(
        Modifier.fillMaxWidth().background(if (mine) c.accentSoft else c.bgLayer1).padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            rank,
            Modifier.width(28.dp),
            style = style,
            color = rankTone,
            fontWeight = if (rank == "1") FontWeight.SemiBold else weight,
        )
        Column(Modifier.weight(1f)) {
            Text(name, style = style, color = tone, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(played, Modifier.width(32.dp), style = style, color = tone, textAlign = TextAlign.End)
        Text(diff, Modifier.width(40.dp), style = style, color = tone, textAlign = TextAlign.End)
        Text(points, Modifier.width(40.dp), style = style, color = tone, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
    }
}

@Composable
private fun ColumnScope.GameRows(
    hub: SportsHub,
    games: List<Game>,
    onOpen: (Game) -> Unit,
) {
    games.forEachIndexed { i, g ->
        GameRow(hub, g) { onOpen(g) }
        if (i < games.lastIndex) HorizontalDivider(Modifier.padding(start = 76.dp), thickness = Hairline, color = Cp.colors.border)
    }
}

@Composable
private fun GameRow(
    hub: SportsHub,
    g: Game,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val fav = hub.prefs.teams(g.sport).map { it.id }
    val live = g.state == GameState.LIVE
    val clockColor =
        when {
            live -> c.error
            g.state == GameState.PRE -> c.accentText
            else -> c.labelSecondary
        }
    Row(
        Modifier.fillMaxWidth().heightIn(
            min = 56.dp,
        ).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            clockOf(hub, g),
            Modifier.width(48.dp),
            style = MaterialTheme.typography.labelMedium,
            color = clockColor,
            fontWeight = if (live) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            SideLine(g.home, g.home.teamId in fav, g.state != GameState.PRE)
            SideLine(g.away, g.away.teamId in fav, g.state != GameState.PRE)
        }
    }
}

@Composable
private fun SideLine(
    s: Side,
    mine: Boolean,
    started: Boolean,
) {
    val c = Cp.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (mine) "★ " else "") + s.name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (started) {
            Text(
                s.score?.toString() ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** Live games get the hero card (Stitch 16); their ids, oldest start first (board order). */
internal fun liveHeroIds(games: List<Game>): List<String> {
    return games.filter { it.state == GameState.LIVE }.map { it.id }
}

/** Initials for a team circle: first letters of the first two words ("Real Madrid" → "RM"). */
internal fun teamInitials(name: String): String {
    return name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
}

/** The circle text for a side: the source abbreviation, else the team's first letter. */
internal fun sideAbbr(side: Side): String {
    return side.abbr.ifBlank { side.name.firstOrNull()?.let { it.uppercase() } ?: "" }
}

@Composable
private fun liveHero(
    hub: SportsHub,
    g: Game,
    onOpen: (Game) -> Unit,
) {
    val version by hub.prefs.version.collectAsState()
    val watched = remember(version, g.id) { g.id in hub.prefs.watches() }
    liveHeroCard(
        g,
        clockOf(hub, g),
        watched,
        { hub.prefs.watchMoments(g.id, if (watched) emptySet() else setOf(Moment.FINAL), g.leagueId) },
        { onOpen(g) },
        hub.leagueById(g.leagueId)?.name.orEmpty(),
    )
}

/** 2.0 live card (Stitch 16): league + clock pill, teams around the score, scorers, the watch pill. */
@Composable
internal fun liveHeroCard(
    g: Game,
    clock: String,
    watched: Boolean,
    onWatch: () -> Unit,
    onOpen: () -> Unit,
    league: String = Leagues.byId(g.leagueId)?.name.orEmpty(),
) {
    val c = Cp.colors
    val vs = stringResource(R.string.sports_vs, g.home.name, g.away.name)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.lg)
            .panelFill().panelLine(Radius.lg)
            .clickable(role = Role.Button, onClickLabel = vs, onClick = onOpen)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        heroTopRow(league, clock)
        MatchScore(g)
        if (g.events.isNotEmpty()) {
            Text(
                g.events.joinToString(" · ") { e ->
                    val glyph = if (e.kind == EventKind.GOAL) "⚽" else "🟥"
                    listOfNotNull(glyph, e.clock.ifBlank { null }, e.player).joinToString(" ")
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        heroWatchPill(watched, onWatch)
    }
}

@Composable
private fun heroTopRow(
    league: String,
    clock: String,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            league,
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = c.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            Modifier
                .clip(CircleShape)
                .background(c.bgModule)
                .padding(horizontal = Space.md, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            StateDot(c.accent, size = Space.sm)
            Text(
                clock,
                style = MaterialTheme.typography.labelLarge,
                color = c.accentText,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun heroWatchPill(
    watched: Boolean,
    onWatch: () -> Unit,
) {
    val c = Cp.colors
    val watchLabel = stringResource(if (watched) R.string.sports_unwatch else R.string.sports_watch)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Space.touch)
            .clip(CircleShape)
            .background(c.bgModule)
            .clickable(role = Role.Button, onClickLabel = watchLabel, onClick = onWatch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(CpIcons.Bell, null, Modifier.size(Space.lg), tint = c.accentText)
        Spacer(Modifier.width(Space.xs))
        Text(
            watchLabel,
            style = MaterialTheme.typography.labelLarge,
            color = c.labelPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun abbrCircle(text: String) {
    Box(
        Modifier.size(Space.xxl).clip(CircleShape).background(Cp.colors.bgModule),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.labelPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ColumnScope.comingRows(
    hub: SportsHub,
    games: List<Game>,
    onOpen: (Game) -> Unit,
) {
    games.forEachIndexed { i, g ->
        comingRow(hub, g) { onOpen(g) }
        if (i < games.lastIndex) {
            HorizontalDivider(Modifier.padding(start = Space.lg), thickness = Hairline, color = Cp.colors.border)
        }
    }
}

/** 2.0 upcoming row (Stitch 16): accent day + time, then the pairing and its league on one line. */
@Composable
private fun comingRow(
    hub: SportsHub,
    g: Game,
    onClick: () -> Unit,
) {
    val dayLabel = comingDayLabel(hub, g)
    val timeText = DateTimeFormatter.ofPattern("HH:mm").withZone(hub.zone).format(Instant.ofEpochMilli(g.start))
    val league = hub.leagueById(g.leagueId)?.name.orEmpty()
    val vs = stringResource(R.string.sports_vs, g.home.name, g.away.name)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Space.touch)
            .clickable(role = Role.Button, onClickLabel = "$dayLabel $timeText · $vs", onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(
            "$dayLabel $timeText",
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.accentText,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Text(
            "· $vs" + if (league.isBlank()) "" else " · $league",
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun comingDayLabel(
    hub: SportsHub,
    g: Game,
): String {
    val date = Instant.ofEpochMilli(g.start).atZone(hub.zone).toLocalDate()
    val today = hub.today()
    return when {
        date == today -> stringResource(R.string.sports_today)
        date == today.plusDays(1) -> stringResource(R.string.sports_tomorrow)
        else -> date.dayOfWeek.getDisplayName(TextStyle.SHORT, LocalConfiguration.current.locales[0])
    }
}

/** 2.0 followed teams (Stitch 16): one initials chip per favourite team of the selected sport. */
@Composable
private fun followedTeamsRow(
    hub: SportsHub,
    sport: Sport?,
) {
    val favs = hub.favorites().filter { sport == null || hub.leagueById(it.leagueId)?.sport == sport }
    if (favs.isEmpty()) return
    SectionHeader(stringResource(R.string.sports_followed_section))
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        favs.forEach { fav -> favTeamChip(teamInitials(fav.name), fav.name) }
    }
}

@Composable
private fun favTeamChip(
    initials: String,
    name: String,
) {
    Row(
        Modifier
            .heightIn(min = Space.touch)
            .clip(CircleShape)
            .panelFill()
            .hairline(CircleShape, Cp.colors.border)
            .padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        abbrCircle(initials)
        Text(name, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GameSheet(
    hub: SportsHub,
    g: Game,
    onDismiss: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val c = Cp.colors
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val version by hub.prefs.version.collectAsState()
    var detailTab by rememberSaveable(g.id) { mutableIntStateOf(0) }
    var tick by remember(g.id) { mutableIntStateOf(0) }
    var stale by remember(g.id) { mutableStateOf<Long?>(null) }
    val current by produceState(g, g.id, tick) {
        if (tick > 0) {
            val day = Instant.ofEpochMilli(g.start).atZone(hub.zone).toLocalDate()
            val league = hub.leagueById(g.leagueId) ?: return@produceState
            val board = withContext(Dispatchers.IO) { runCatching { hub.gamesOf(listOf(league), day) }.getOrNull() } ?: return@produceState
            stale = board.staleAtMs
            board.games.firstOrNull { it.id == g.id }?.let { value = it }
        }
    }
    LiveRefresh(hub, listOf(current)) { tick++ }
    val summary by produceState<dev.clavent.sports.MatchSummary?>(null, g.id, tick, detailTab) {
        val league = hub.leagueById(g.leagueId) ?: return@produceState
        if (hub.prefs.espnCode(league) != null || (detailTab != 0 && tick == 0)) {
            withContext(Dispatchers.IO) { runCatching { hub.summary(current).getOrNull() }.getOrNull() }?.let { value = it }
        }
    }
    val moments = remember(version) { hub.prefs.moments(g.id) }
    val ask = stringResource(R.string.sports_ask_prompt, g.home.name, g.away.name)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = c.bgLayer1) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            stale?.let {
                val time = DateTimeFormatter.ofPattern("dd MMM HH:mm").withZone(hub.zone).format(Instant.ofEpochMilli(it))
                Note(stringResource(R.string.sports_feed_stale, time), warn = true)
            }
            MatchBody(current, hub.leagueName(current.leagueId), clockOf(hub, current), summary, detailTab) { detailTab = it }
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (current.state != GameState.POST) {
                    Text(stringResource(R.string.sports_watch_title), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Moment.entries.filter { it == Moment.FINAL || current.sport == Sport.FOOTBALL }.forEach { moment ->
                            val label = when (moment) {
                                Moment.GOAL -> R.string.sports_watch_goal
                                Moment.RED -> R.string.sports_watch_card
                                Moment.HALF -> R.string.sports_watch_half
                                Moment.FINAL -> R.string.sports_watch_full
                            }
                            val on = moment in moments
                            CpFilterChip(on, {
                                hub.prefs.watchMoments(g.id, if (on) moments - moment else moments + moment, g.leagueId)
                            }, stringResource(label), multi = true)
                        }
                    }
                }
                CpButton(
                    stringResource(R.string.sports_ask),
                    {
                        onDismiss()
                        onAsk(ask)
                    },
                    primary = false,
                )
            }
        }
    }
}

@Composable
private fun <T> Chips(
    items: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onPick: (T) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        items.forEach { item -> CpFilterChip(item == selected, { onPick(item) }, label(item)) }
    }
}

/**
 * Failed leagues with the way to read them again, and the last-update line when the daily budget is spent (cached games
 * stay). The leagues that did load answer from the hub's cache, so [onRetry] asks the source only for the missing ones.
 */
@Composable
private fun Failed(
    hub: SportsHub,
    b: Board,
    onRetry: () -> Unit,
) {
    if (b.failed.isNotEmpty()) {
        Note(stringResource(R.string.sports_failed, b.failed.joinToString(", ") { it.name }), warn = true)
        CpButton(stringResource(R.string.sports_retry_missing), onRetry, primary = false)
    }
    val staleAt = b.staleAtMs
    if (staleAt != null) {
        val at = DateTimeFormatter.ofPattern("dd MMM HH:mm").withZone(hub.zone).format(Instant.ofEpochMilli(staleAt))
        Note(stringResource(if (b.budgetExhausted) R.string.sports_budget_exhausted else R.string.sports_feed_stale, at), warn = true)
    }
}

@Composable
private fun Note(
    text: String,
    warn: Boolean = false,
) {
    Text(
        text,
        Modifier.fillMaxWidth().clip(Radius.md).background(if (warn) Cp.colors.warnSoft else Cp.colors.bgLayer1).padding(Space.md),
        style = MaterialTheme.typography.bodySmall,
        color = if (warn) Cp.colors.onWarnSoft else Cp.colors.labelSecondary,
    )
}

private fun sectionTitle(s: SportsView.Section) =
    when (s) {
        SportsView.Section.FAVORITE -> R.string.sports_section_favorite
        SportsView.Section.LIVE -> R.string.sports_section_live
        SportsView.Section.COMING -> R.string.sports_section_coming
        SportsView.Section.DONE -> R.string.sports_section_done
    }

/** Start time before the game, the live clock (with the quarter in basketball) during, the source's result after. */
@Composable
private fun clockOf(
    hub: SportsHub,
    g: Game,
): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return when (g.state) {
        GameState.PRE -> DateTimeFormatter.ofPattern("HH:mm").withZone(hub.zone).format(java.time.Instant.ofEpochMilli(g.start))
        else -> periodClock(g) { id, args -> ctx.getString(id, *args) }
    }
}
