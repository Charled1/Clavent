package dev.clavent.sports.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.sports.EventKind
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Lineup
import dev.clavent.sports.MatchSummary
import dev.clavent.sports.Side
import dev.clavent.sports.StatLine
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

@Composable
internal fun DayStrip(
    today: LocalDate,
    selected: LocalDate,
    pick: (LocalDate) -> Unit,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val formatter = DateTimeFormatter.ofPattern("d MMMM EEEE", locale)
    val base = if (selected in today.minusDays(3)..today.plusDays(3)) today else selected
    Row(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.SpaceBetween) {
        for (offset in -3L..3L) {
            val day = base.plusDays(offset)
            val on = day == selected
            Column(
                Modifier.weight(1f).clip(Radius.md)
                    .background(if (on) c.accent else c.bgBase)
                    .selectable(on, role = Role.Tab) { pick(day) }
                    .semantics { contentDescription = formatter.format(day) }
                    .padding(vertical = Space.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).trimEnd('.').take(3),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (on) c.onAccent else c.labelSecondary,
                    maxLines = 1,
                )
                Text(day.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, color = if (on) c.onAccent else c.labelPrimary)
            }
        }
    }
    Text(formatter.format(selected), Modifier.padding(top = Space.md), color = c.labelTertiary, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun SportTabs(
    labels: List<String>,
    tab: Int,
    onPick: (Int) -> Unit,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { index, label ->
            val active = index == tab
            Box(
                Modifier.weight(1f).heightIn(min = Space.touch).selectable(active, role = Role.Tab) { onPick(index) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier.padding(horizontal = 2.dp, vertical = Space.sm),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    color = if (active) c.accentText else c.labelSecondary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (active) 3.dp else 1.dp).background(if (active) c.accent else c.border))
            }
        }
    }
}

@Composable
internal fun MatchScore(g: Game) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Club(g.home, Modifier.weight(1f), true)
        Text(
            if (g.home.score == null || g.away.score == null || g.state == GameState.PRE) "–" else "${g.home.score}–${g.away.score}",
            Modifier.padding(horizontal = Space.xs),
            color = c.labelPrimary,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Club(g.away, Modifier.weight(1f), false)
    }
    Disputed(g, Modifier.fillMaxWidth().wrapContentWidth())
}

@Composable
private fun Club(
    side: Side,
    modifier: Modifier,
    home: Boolean,
) {
    val c = Cp.colors
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(if (home) c.accent else c.labelPrimary),
            contentAlignment = Alignment.Center,
        ) {
            Text(sideAbbr(side).take(2), color = if (home) c.onAccent else c.bgBase, style = MaterialTheme.typography.titleMedium)
        }
        Text(side.name, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun MatchBody(
    g: Game,
    clock: String,
    summary: MatchSummary?,
    tab: Int,
    pick: (Int) -> Unit,
) {
    val c = Cp.colors
    Text(clock, Modifier.fillMaxWidth(), color = if (g.state == GameState.LIVE) c.error else c.labelSecondary, textAlign = TextAlign.Center)
    MatchScore(g)
    if (g.periods.isNotEmpty()) {
        Text(g.periods.joinToString("   ") { "${it.first}–${it.second}" }, Modifier.fillMaxWidth(), color = c.labelSecondary, textAlign = TextAlign.Center)
    }
    g.tv?.let { Text(stringResource(R.string.sports_tv, it), color = c.labelSecondary) }
    SportTabs(listOf(R.string.sports_flow, R.string.sports_squads, R.string.sports_compare).map { stringResource(it) }, tab, pick)
    when (tab) {
        0 -> Timeline(g, summary)
        1 -> Squads(summary?.lineups.orEmpty(), g.state)
        2 -> Comparison(summary?.stats.orEmpty())
    }
}

@Composable
private fun Timeline(
    g: Game,
    summary: MatchSummary?,
) {
    val c = Cp.colors
    if (g.state == GameState.LIVE) Text(stringResource(R.string.sports_watch_source), color = c.labelSecondary, style = MaterialTheme.typography.bodySmall)
    if (g.events.isEmpty() && summary?.events.isNullOrEmpty()) {
        Text(stringResource(if (g.state == GameState.PRE) R.string.sports_lineup_wait else R.string.sports_no_events), color = c.labelSecondary)
    }
    g.events.asReversed().forEach { event ->
        val card = event.kind == EventKind.RED_CARD
        val team = listOf(g.home, g.away).find { it.teamId == event.teamId }?.name
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(event.clock, Modifier.widthIn(min = 44.dp), style = MaterialTheme.typography.titleSmall, color = c.labelSecondary)
            Box(Modifier.size(12.dp).clip(if (card) Radius.sm else CircleShape).background(if (card) c.error else c.accent))
            Column(Modifier.weight(1f)) {
                val kind = stringResource(if (card) R.string.sports_red_card else R.string.sports_goal)
                Text(event.player ?: kind, color = c.labelPrimary, style = MaterialTheme.typography.bodyLarge)
                Text(listOfNotNull(kind.takeIf { event.player != null }, team).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
        }
    }
    if (g.events.isEmpty()) summary?.events?.asReversed()?.forEach { Text(it, color = c.labelPrimary) }
}

@Composable
private fun Squads(
    lineups: List<Lineup>,
    state: GameState,
) {
    val c = Cp.colors
    if (lineups.isEmpty()) {
        Text(stringResource(if (state == GameState.PRE) R.string.sports_lineup_wait else R.string.sports_unavailable), color = c.labelSecondary)
        return
    }
    var picked by remember(lineups) { mutableStateOf(lineups.first()) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        lineups.forEach { team -> CpFilterChip(team == picked, { picked = team }, team.team) }
    }
    val formation = picked.formation
    if (!formation.isNullOrBlank()) Text(formation, style = MaterialTheme.typography.headlineSmall, color = c.labelPrimary)
    val rows = formation?.split('-')?.mapNotNull { it.toIntOrNull() }.orEmpty()
    val numbers = picked.starters.map { it.substringBefore(' ').toIntOrNull() }
    if (rows.isNotEmpty() && rows.all { it in 1..5 } && rows.sum() + 1 == picked.starters.size && numbers.all { it != null } && picked.ordered) {
        Pitch(picked, listOf(1) + rows)
    } else {
        picked.starters.forEach { Text(it, color = c.labelPrimary) }
    }
    if (picked.cameOn.isNotEmpty()) {
        Text(stringResource(R.string.sports_substituted), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        picked.cameOn.forEach { Text(it, color = c.labelSecondary) }
    }
}

@Composable
private fun Pitch(
    team: Lineup,
    rows: List<Int>,
) {
    val c = Cp.colors
    var player by remember(team) { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxWidth().clip(Radius.lg).background(c.accent.copy(alpha = .10f))) {
        Canvas(Modifier.matchParentSize()) {
            val line = c.accent.copy(alpha = .45f)
            val stroke = Stroke(1.dp.toPx())
            drawLine(line, Offset(0f, center.y), Offset(size.width, center.y), stroke.width)
            drawCircle(line, size.width * .13f, style = stroke)
            val area = Size(size.width * .52f, size.height * .14f)
            drawRect(line, Offset((size.width - area.width) / 2, 0f), area, style = stroke)
            drawRect(line, Offset((size.width - area.width) / 2, size.height - area.height), area, style = stroke)
        }
        Column(Modifier.fillMaxWidth().padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            rows.indices.reversed().forEach { i ->
                val start = rows.take(i).sum()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    team.starters.subList(start, start + rows[i]).forEach { name ->
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).background(if (player == name) c.labelPrimary else c.accent)
                                .clickable(role = Role.Button) { player = name }.semantics { contentDescription = name },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(name.substringBefore(' '), color = if (player == name) c.bgBase else c.onAccent, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }
        }
    }
    Text(player ?: stringResource(R.string.sports_pitch_hint), color = c.labelPrimary)
}

@Composable
private fun Comparison(lines: List<StatLine>) {
    val c = Cp.colors
    if (lines.isEmpty()) Text(stringResource(R.string.sports_unavailable), color = c.labelSecondary)
    lines.forEach { stat ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stat.home, color = c.labelPrimary, style = MaterialTheme.typography.titleSmall)
                Text(stat.label, Modifier.weight(1f).padding(horizontal = Space.sm), textAlign = TextAlign.Center, color = c.labelSecondary)
                Text(stat.away, color = c.labelPrimary, style = MaterialTheme.typography.titleSmall)
            }
            val h = stat.home.removeSuffix("%").toFloatOrNull()
            val a = stat.away.removeSuffix("%").toFloatOrNull()
            if (h != null && a != null && h >= 0 && a >= 0 && (h + a).isFinite() && h + a > 0) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.labelTertiary.copy(alpha = .4f))) {
                    Box(Modifier.fillMaxWidth(h / (h + a)).height(6.dp).background(c.accent))
                }
            }
        }
    }
}

/** The circle text for a side: the source abbreviation, else the team's first letter. */
internal fun sideAbbr(side: Side): String = side.abbr.ifBlank { side.name.firstOrNull()?.uppercase().orEmpty() }
