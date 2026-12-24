package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.sports.FavTeam
import dev.clavent.sports.League
import dev.clavent.sports.Leagues
import dev.clavent.sports.NotifyLevel
import dev.clavent.sports.Region
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.Team
import dev.clavent.sports.ui.alertsHint
import dev.clavent.sports.ui.notifyName
import dev.clavent.sports.ui.sportName
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.searchAnchor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Settings › Sports (ADR-0046): the teams followed in one sentence, then per sport the switch, "your team", Turkish and
 * international leagues and alerts; the lock-screen live card for all. Only sports the catalog has a source for are listed.
 */
@Composable
fun SportsPage(hub: SportsHub) {
    val prefs = hub.prefs
    val openPage = LocalOpenSettingsPage.current
    val version by prefs.version.collectAsState()
    var picking by remember { mutableStateOf<Sport?>(null) }
    var mappedRefresh by remember { mutableIntStateOf(0) }
    val teams = remember(version) { Leagues.sports().filter { prefs.enabled(it) }.flatMap { prefs.teams(it) }.map { it.name } }
    Column {
        MoneyHeadline(
            if (teams.isEmpty()) stringResource(R.string.sports_said_none) else stringResource(R.string.sports_said_teams, teams.joinToString(", ")),
        )
        MoneyText(stringResource(R.string.settings_sports_intro))
        Leagues.sports().forEach { s -> SportSection(hub, s, version, openPage) { picking = s } }
        val lock = remember(version) { prefs.lockCard() }
        PlainSection(stringResource(R.string.sports_live_section)) {
            PlainSwitch(stringResource(R.string.settings_sports_lock), stringResource(R.string.settings_sports_lock_desc), lock, last = true) {
                prefs.setLockCard(it)
            }
        }
        if (prefs.personal) FeedSettings(hub, version)
        MappedSourcesSection(hub, mappedRefresh) { mappedRefresh++ }
    }
    picking?.let { s -> TeamPicker(hub, s) { picking = null } }
}

@Composable
private fun SportSection(
    hub: SportsHub,
    sport: Sport,
    version: Int,
    openPage: (SettingsPage) -> Unit,
    onAddTeam: () -> Unit,
) {
    val prefs = hub.prefs
    val on = remember(version) { prefs.enabled(sport) }
    val rich = on && hub.sportCovered(sport)
    PlainSection(stringResource(sportName(sport))) {
        PlainSwitch(stringResource(R.string.settings_sports_show), null, on, last = !rich) { prefs.setEnabled(sport, it) }
        SportNotes(hub, sport, on, openPage)
        if (rich) {
            val teams = remember(version) { prefs.teams(sport) }
            Column(Modifier.searchAnchor(stringResource(R.string.settings_sports_team))) {
                teams.forEach { team ->
                    MoneyLine(
                        team.name,
                        Leagues.byId(team.leagueId)?.name,
                        action = stringResource(R.string.remove),
                        onAction = { prefs.followTeam(sport, team, false) },
                    )
                }
                MoneyGo(stringResource(R.string.sports_team_add), Modifier, onClick = onAddTeam)
                HorizontalDivider(color = Cp.colors.border)
            }
            val followed = remember(version) { prefs.followed() }
            Region.entries.forEach { r ->
                val leagues = Leagues.of(sport).filter { it.region == r }
                if (leagues.isNotEmpty()) LeagueFold(r, leagues, followed, prefs::setFollowed)
            }
            val level = remember(version) { prefs.notify(sport) }
            PlainPick(
                stringResource(R.string.settings_sports_alerts),
                NotifyLevel.entries.map { stringResource(notifyName(it)) },
                NotifyLevel.entries.indexOf(level),
                detail = stringResource(alertsHint(sport, level)),
                last = true,
            ) { prefs.setNotify(sport, NotifyLevel.entries[it]) }
        }
    }
}

@Composable
private fun FeedSettings(
    hub: SportsHub,
    version: Int,
) {
    val prefs = hub.prefs
    var editing by remember { mutableStateOf<League?>(null) }
    PlainSection(stringResource(R.string.sports_feed_title)) {
        val leagues = Leagues.ALL.filter { prefs.enabled(it.sport) }
        leagues.forEach { league ->
            val code = remember(league, version) { prefs.espnCode(league) }
            val status =
                when {
                    code != null -> stringResource(R.string.sports_feed_path, code)
                    prefs.feed(league) == "vault" -> stringResource(R.string.sports_feed_vault)
                    else -> stringResource(R.string.sports_feed_off)
                }
            PlainDoor(league.name, status, last = league == leagues.last()) { editing = league }
        }
        if (prefs.canUndoFeed()) MoneyGo(stringResource(R.string.sports_feed_undo), Modifier) { prefs.undoFeed() }
    }
    editing?.let { league -> FeedDialog(hub, league) { editing = null } }
}

@Composable
private fun FeedDialog(hub: SportsHub, league: League, close: () -> Unit) {
    val prefs = hub.prefs
    val providers = buildList {
        if (league.sport != Sport.VOLLEYBALL) add("espn" to R.string.sports_feed_espn)
        if (hub.vaultAvailable(league)) add("vault" to R.string.sports_feed_vault)
        add("off" to R.string.sports_feed_off)
    }
    var chosen by remember { mutableStateOf(prefs.feed(league)) }
    var code by remember { mutableStateOf(prefs.espnCode(league) ?: league.id) }
    var pace by remember { mutableStateOf(prefs.refreshMinutes().toString()) }
    val valid = chosen != "espn" || dev.clavent.sports.SportsPrefs.validCode(code)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(league.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                WordChoices(providers.map { stringResource(it.second) }, providers.indexOfFirst { it.first == chosen }) { chosen = providers[it].first }
                if (chosen == "espn") {
                    OutlinedTextField(code, { code = it }, label = { Text(stringResource(R.string.sports_feed_code)) }, singleLine = true, isError = !valid)
                }
                OutlinedTextField(pace, { pace = it }, label = { Text(stringResource(R.string.sports_feed_minutes)) }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (prefs.setFeed(league, chosen, code, pace.toInt())) close() },
                enabled = valid && (pace.toIntOrNull() ?: 0) in 1..30 && providers.any { it.first == chosen },
            ) { Text(stringResource(R.string.sports_feed_save)) }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.dialog_close)) } },
    )
}

/** The leagues of one region behind a line that names the followed ones; each has its own switch inside. */
@Composable
private fun LeagueFold(
    region: Region,
    leagues: List<League>,
    followed: Set<String>,
    onFollow: (String, Boolean) -> Unit,
) {
    val names = leagues.filter { it.id in followed }.joinToString(", ") { it.name }
    DiagFold(
        stringResource(if (region == Region.TR) R.string.settings_sports_leagues_tr else R.string.settings_sports_leagues_int),
        names.ifEmpty { stringResource(R.string.sports_set_no_league) },
    ) {
        leagues.forEach { league ->
            PlainSwitch(league.name, null, league.id in followed, last = league == leagues.last()) { onFollow(league.id, it) }
        }
    }
}

/**
 * ADR-0076: the agent-managed sports sources (Bağlı kaynaklar). Read-only except delete: sport/league,
 * service host and the last fetch outcome; deleting a mapping never touches the vault service or key.
 */
@Composable
private fun MappedSourcesSection(
    hub: SportsHub,
    refresh: Int,
    onRemoved: () -> Unit,
) {
    val store = hub.mappingStore ?: return
    val mappings = remember(refresh) { store.list() }
    if (mappings.isEmpty()) return
    PlainSection(stringResource(R.string.settings_sports_mapped_title)) {
        mappings.forEach { mapping ->
            val leagueName = hub.leagueById(mapping.resolvedLeagueId)?.name ?: mapping.resolvedLeagueId
            val sportLabel = mapping.sportEnum?.let { stringResource(sportName(it)) } ?: mapping.sport
            val fetch = store.fetchStatus(mapping.id)
            val status =
                if (fetch == null) {
                    stringResource(R.string.settings_sports_mapped_never)
                } else {
                    val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(fetch.atMs))
                    stringResource(R.string.settings_sports_mapped_status, fetch.status, fetch.count, whenText)
                }
            MoneyLine(
                "$sportLabel, $leagueName",
                (store.hostOf(mapping.serviceId) ?: mapping.serviceId) + "\n" + status,
                action = stringResource(R.string.api_keys_delete),
                onAction = {
                    store.remove(mapping.id)
                    onRemoved()
                },
                last = mapping == mappings.last(),
            )
        }
    }
}

/** Honest notes under a sport's switch: a missing BYOK key, or a sport no source covers yet. */
@Composable
private fun SportNotes(
    hub: SportsHub,
    sport: Sport,
    on: Boolean,
    openPage: (SettingsPage) -> Unit,
) {
    if (on && !hub.prefs.personal && sport == Sport.FOOTBALL && !hub.liveFootballKeyPresent()) {
        MoneyNote(stringResource(R.string.sports_no_key))
        MoneyGo(stringResource(R.string.sports_no_key_button), Modifier) { openPage(SettingsPage.API_KEYS) }
    }
    if (on && !hub.sportCovered(sport)) MoneyNote(stringResource(R.string.sports_no_source))
}

/** "Your team": searches the teams of the sport's leagues by name (Turkish letters ignored). */
@Composable
private fun TeamPicker(
    hub: SportsHub,
    sport: Sport,
    onDone: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val found by produceState<List<Team>?>(emptyList(), query) {
        if (query.isBlank()) {
            value = emptyList()
            return@produceState
        }
        delay(300)
        value = null
        value = withContext(Dispatchers.IO) { hub.searchTeams(query) }.filter { Leagues.byId(it.leagueId)?.sport == sport }.distinctBy { it.id }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.settings_sports_team)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.settings_sports_team_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    val list = found
                    if (list != null && list.isEmpty() && query.isNotBlank()) {
                        Text(stringResource(R.string.settings_sports_team_nothing), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                    }
                    list.orEmpty().forEach { t ->
                        Text(
                            t.name + " · " + Leagues.byId(t.leagueId)?.name.orEmpty(),
                            Modifier.fillMaxWidth().heightIn(min = Space.touch).clickable(role = Role.Button) {
                                hub.prefs.followTeam(sport, FavTeam(t.id, t.name, t.leagueId), true)
                                onDone()
                            }.padding(vertical = Space.md),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDone) { Text(stringResource(R.string.dialog_close)) } },
    )
}
