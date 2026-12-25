package dev.clavent.sports.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.sports.League
import dev.clavent.sports.LeagueRules
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.StandingRow
import dev.clavent.sports.Standings
import dev.clavent.sports.project
import dev.clavent.ui.FormBody
import dev.clavent.ui.FormWindow
import dev.clavent.ui.settings.AskChoice
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.WordSentence
import dev.clavent.ui.theme.emptyState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.loadingBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A league's standings; the league is a word of the sentence that opens the others. */
@Composable
internal fun TableTab(
    hub: SportsHub,
    ask: SportsAsk,
    sport: Sport?,
) {
    val leagues = remember(ask, sport) { hub.visibleLeagues().filter { sport == null || it.sport == sport } }
    val first = remember(ask, sport) { hub.boardLeagues().firstOrNull { sport == null || it.sport == sport } ?: leagues.firstOrNull() }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val league = leagues.firstOrNull { it.id == picked } ?: first
    if (league == null) {
        emptyState(stringResource(R.string.sports_no_league))
        return
    }
    var tick by remember { mutableIntStateOf(0) }
    val table by produceState<UiState<Standings>>(UiState.Loading, league, ask, tick) {
        value = UiState.Loading
        value = withContext(Dispatchers.IO) { tableState(runCatching { hub.standings(league).getOrThrow() }) }
    }
    when (val s = table) {
        is UiState.Content -> TableContent(hub, league, s.value) { asking = true }
        else -> {
            TableSaid(stringResource(R.string.sports_table_of, SLOT), league) { asking = true }
            when (s) {
                is UiState.Error -> errorState(stringResource(R.string.sports_table_failed), { tick++ }, stringResource(R.string.sports_retry))
                UiState.Empty -> emptyState(stringResource(R.string.sports_table_empty))
                else -> loadingBlock()
            }
        }
    }
    if (asking) {
        AskSheet(stringResource(R.string.sports_which_league), { asking = false }) {
            leagues.forEach { l ->
                AskChoice(l.name, null, l.id == league.id, last = l == leagues.last()) {
                    picked = l.id
                    asking = false
                }
            }
        }
    }
}

/** Where the league's name goes in a sentence that is filled twice: first the figures, then the tappable word. */
private const val SLOT = "%1\$s"

@Composable
private fun TableSaid(
    template: String,
    league: League,
    onLeague: () -> Unit,
) = WordSentence(
    template,
    listOf(SentenceWord(league.name, onLeague)),
    MaterialTheme.typography.headlineSmall,
    Modifier.padding(top = Space.md, bottom = Space.sm),
    color = Cp.colors.labelPrimary,
)

/** The standings themselves; [TableTab] owns the read's Loading/Empty/Error states. */
@Composable
internal fun TableContent(
    hub: SportsHub,
    league: League,
    standings: Standings,
    onLeague: () -> Unit,
) {
    val rules = hub.prefs.rules(league.id)
    val ids = hub.prefs.teams(league.sport).map { it.id }
    val teams = standings.rows.filter { it.teamId in ids }
    var picked by remember(standings.leagueId) { mutableStateOf<String?>(null) }
    val team = teams.firstOrNull { it.teamId == picked } ?: teams.firstOrNull()
    var outcome by remember(team?.teamId, rules) { mutableIntStateOf(0) }
    TableSaid(standingSaid(league, standings, team, rules, outcome), league, onLeague)
    standings.staleAtMs?.let { Stale(hub, it) }
    if (teams.size > 1) Chips(teams, team, { it?.name.orEmpty() }) { picked = it?.teamId }
    if (team != null && rules != null && league.sport == Sport.FOOTBALL) NextResult(outcome) { outcome = it }
    val points = stringResource(if (league.sport == Sport.BASKETBALL) R.string.sports_table_record else R.string.sports_table_points)
    standings.rows.groupBy { it.group }.forEach { (group, rows) ->
        if (group == null) TableRows(rows, points, rules, ids) else MoneySection(group) { TableRows(rows, points, rules, ids) }
    }
    if (league.sport == Sport.FOOTBALL) RulesLine(league, rules) { hub.prefs.setRules(league.id, it) }
}

/** The followed team's place, or the one it would take after the result being tried. */
@Composable
private fun standingSaid(
    league: League,
    standings: Standings,
    team: StandingRow?,
    rules: LeagueRules?,
    outcome: Int,
): String {
    if (team == null) return stringResource(R.string.sports_table_of, SLOT)
    val next = if (outcome == 0) null else standings.project(team.teamId, rules, outcome)
    return when {
        next != null -> stringResource(R.string.sports_place_if, SLOT, team.name, next.rank, next.points.toString())
        league.sport == Sport.BASKETBALL -> stringResource(R.string.sports_place, SLOT, team.name, team.rank.toString())
        else -> stringResource(R.string.sports_place_points, SLOT, team.name, team.rank.toString(), team.points)
    }
}

@Composable
private fun NextResult(
    outcome: Int,
    onPick: (Int) -> Unit,
) {
    val labels = listOf(R.string.sports_scenario_now, R.string.sports_scenario_win, R.string.sports_scenario_draw, R.string.sports_scenario_loss)
    MoneyText(stringResource(R.string.sports_what_if))
    Chips(labels.indices.toList(), outcome, { stringResource(labels[it]) }, onPick)
    if (outcome != 0) MoneyNote(stringResource(R.string.sports_scenario_note))
}

@Composable
private fun TableRows(
    rows: List<StandingRow>,
    points: String,
    rules: LeagueRules?,
    mine: List<String>,
) = Column(Modifier.padding(top = Space.md)) {
    TableLine(listOf("", "", stringResource(R.string.sports_table_played), stringResource(R.string.sports_table_diff), points), head = true)
    rows.forEach { r ->
        if (rules?.relegate == r.rank) HorizontalDivider(color = Cp.colors.error)
        TableLine(listOf(r.rank.toString(), r.name, r.played.toString(), r.diff, r.points), mine = r.teamId in mine, note = r.note)
        if (rules?.qualify == r.rank) HorizontalDivider(color = Cp.colors.accent)
    }
}

/** [cells]: place, name, played, difference, points. */
@Composable
private fun TableLine(
    cells: List<String>,
    head: Boolean = false,
    mine: Boolean = false,
    note: String? = null,
) {
    val c = Cp.colors
    val tone = if (head) c.labelTertiary else c.labelPrimary
    val style = if (head) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    val weight = if (mine) FontWeight.SemiBold else FontWeight.Normal
    Row(
        Modifier.fillMaxWidth().clip(Radius.sm).then(if (mine) Modifier.background(c.accentSoft) else Modifier).padding(horizontal = Space.sm, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(cells[0], Modifier.width(scaled(28.dp)), style = style, color = c.labelTertiary, fontWeight = weight)
        Column(Modifier.weight(1f)) {
            Text(cells[1], style = style, color = tone, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        cells.drop(2).forEachIndexed { i, cell ->
            Text(
                cell,
                Modifier.width(scaled(if (i == 0) 32.dp else 42.dp)),
                style = style,
                color = tone,
                fontWeight = if (i == 2 && !head) FontWeight.SemiBold else weight,
                textAlign = TextAlign.End,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RulesLine(
    league: League,
    rules: LeagueRules?,
    save: (LeagueRules?) -> Unit,
) {
    var edit by remember(league.id) { mutableStateOf(false) }
    val said = if (rules == null) stringResource(R.string.sports_rule_none) else stringResource(R.string.sports_rule_label, rules.win, rules.draw, rules.loss)
    Column(Modifier.padding(top = Space.xl)) {
        MoneyLine(stringResource(R.string.sports_stand_rules), said, action = stringResource(R.string.sports_rule_edit), onAction = { edit = true }, onClick = { edit = true }, last = true)
    }
    if (edit) {
        FormWindow({ edit = false }) {
            RulesPage(league, rules, { edit = false }) {
                save(it)
                edit = false
            }
        }
    }
}

/** What a result is worth and where the lines are drawn; needed to say what the next game would change. */
@Composable
internal fun RulesPage(
    league: League,
    rules: LeagueRules?,
    onBack: () -> Unit,
    onSave: (LeagueRules?) -> Unit,
) = FormBody(league.name, onBack) {
    val labels = listOf(R.string.sports_rule_win, R.string.sports_rule_draw, R.string.sports_rule_loss, R.string.sports_rule_top, R.string.sports_rule_bottom)
    var values by remember { mutableStateOf(listOf(rules?.win, rules?.draw, rules?.loss, rules?.qualify, rules?.relegate).map { it?.toString().orEmpty() }) }
    val numbers = values.map { it.toIntOrNull() }
    val draft = LeagueRules(numbers[0] ?: -1, numbers[1] ?: -1, numbers[2] ?: -1, numbers[3], numbers[4])
    MoneyHeadline(stringResource(R.string.sports_rule_ask))
    MoneyText(stringResource(R.string.sports_rule_opt))
    labels.forEachIndexed { index, label ->
        SayField(
            values[index],
            { input -> if (input.length <= 2 && input.all(Char::isDigit)) values = values.toMutableList().also { it[index] = input } },
            stringResource(label),
            Modifier.padding(top = Space.md),
            most = 1,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailing = {
                // Once a number stands in the field its hint is gone, so the name moves next to it.
                if (values[index].isNotEmpty()) {
                    Text(stringResource(label), Modifier.padding(end = Space.md), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary)
                }
            },
        )
    }
    CpButton(stringResource(R.string.sports_feed_save), { onSave(draft) }, Modifier.padding(top = Space.xl), enabled = draft.valid())
    if (rules != null) MoneyGo(stringResource(R.string.sports_rule_clear), Modifier.padding(top = Space.md), color = Cp.colors.error) { onSave(null) }
}
