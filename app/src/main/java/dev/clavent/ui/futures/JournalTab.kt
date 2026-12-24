package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.R
import dev.clavent.futures.ExitReason
import dev.clavent.futures.Kind
import dev.clavent.futures.Lesson
import dev.clavent.futures.Position
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import java.time.format.DateTimeFormatter
import java.util.Locale


/**
 * Günlük (Stitch 57a): the filtered journal — summary strip, open positions with live P/L in USDT and R,
 * and closed trades grouped by day. A closed row expands to its levels, planned R/R, gate warnings and
 * the lesson it produced. Only real values show; anything unknown is omitted, never invented.
 */
@Composable
fun JournalTab(
    positions: List<Position>,
    lessons: List<Lesson>,
    marks: Map<String, Double>,
    now: Long,
    onShowLesson: (String) -> Unit,
) {
    var kindName by rememberSaveable { mutableStateOf<String?>(null) }
    var last30 by rememberSaveable { mutableStateOf(false) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    val kind = kindName?.let { runCatching { Kind.valueOf(it) }.getOrNull() } ?: journalStartKind(positions)
    val filter = JournalFilter(kind = kind, last30Days = last30)
    val filtered = remember(positions, filter, now) { filteredJournal(positions, filter, now) }
    val (waiting, open) = filtered.filter { it.closedAt == null }.partition { it.pendingUntil != null }
    val groups = remember(filtered, now) { groupClosedByDay(filtered, now) }
    val summary = remember(filtered) { journalSummary(filtered) }
    val lessonByTrade = remember(lessons) { lessons.associateBy { it.tradeId } }
    LazyColumn(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        item {
            JournalFilters(
                kind = kind,
                last30 = last30,
                onKind = { kindName = it.name },
                onPeriod = { last30 = it },
            )
        }
        if (filtered.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.futures_journal_empty),
                    Modifier.padding(Space.md),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelSecondary,
                )
            }
            return@LazyColumn
        }
        if (summary.trades > 0) item { JournalSummaryStrip(summary) }
        val excluded = filtered.count { it.closedAt != null } - summary.trades
        if (excluded > 0) {
            item {
                Text(
                    stringResource(R.string.review_excluded, excluded),
                    Modifier.padding(horizontal = Space.page, vertical = Space.xs),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.warn,
                )
            }
        }
        if (waiting.isNotEmpty()) {
            item { CockpitSection(stringResource(R.string.cl_waiting, waiting.size)) }
            items(waiting, key = { it.id }) { p -> OpenJournalRow(p, null, now) }
        }
        if (open.isNotEmpty()) {
            item { CockpitSection(stringResource(R.string.futures_journal_open_section, open.size)) }
            items(open, key = { it.id }) { p -> OpenJournalRow(p, marks[p.symbol.uppercase()], now) }
        }
        if (groups.isNotEmpty()) {
            item { CockpitSection(stringResource(R.string.futures_journal_closed_section)) }
            groups.forEach { group ->
                item(key = "day-${group.day}") { CockpitSection(dayHeader(group.day, group.label)) }
                items(group.positions, key = { it.id }) { p ->
                    ClosedJournalRow(
                        position = p,
                        expanded = expandedId == p.id,
                        lesson = lessonByTrade[p.id],
                        onToggle = { expandedId = if (expandedId == p.id) null else p.id },
                        onShowLesson = { onShowLesson(p.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun dayHeader(
    day: java.time.LocalDate,
    label: DayLabel,
): String =
    when (label) {
        DayLabel.TODAY -> stringResource(R.string.futures_journal_today)
        DayLabel.YESTERDAY -> stringResource(R.string.futures_journal_yesterday)
        DayLabel.DATE -> day.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault()))
    }

@Composable
private fun JournalFilters(
    kind: Kind,
    last30: Boolean,
    onKind: (Kind) -> Unit,
    onPeriod: (Boolean) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Kind.entries.forEach { option ->
                CpChip(
                    stringResource(tradeKindLabel(option)),
                    { onKind(option) },
                    Modifier.heightIn(min = Space.touch),
                    active = kind == option,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpChip(
                stringResource(R.string.futures_journal_period_30),
                { onPeriod(true) },
                Modifier.heightIn(min = Space.touch),
                active = last30,
            )
            CpChip(
                stringResource(R.string.futures_journal_period_all),
                { onPeriod(false) },
                Modifier.heightIn(min = Space.touch),
                active = !last30,
            )
        }
    }
}

@Composable
private fun JournalSummaryStrip(summary: JournalSummary) {
    val c = Cp.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.page, vertical = Space.xs)
            .clip(Radius.lg)
            .background(c.bgLayer2)
            .hairline(Radius.lg, c.border)
            .padding(Space.md),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
            SummaryStat(
                value = summary.trades.toString(),
                label = stringResource(R.string.futures_journal_summary_trades),
                color = c.labelPrimary,
            )
            SummaryStat(
                value = "%.0f%%".format(summary.winRate * PERCENT),
                label = stringResource(R.string.futures_journal_summary_win),
                color = c.labelPrimary,
            )
            SummaryStat(
                value = fmtR(summary.avgR),
                label = stringResource(R.string.futures_journal_summary_avg_r),
                color = pnlTint(summary.avgR),
            )
            Spacer(Modifier.weight(1f))
            SummaryStat(
                value = signedCents(summary.totalPnl) + " USDT",
                label = stringResource(R.string.futures_journal_summary_pnl),
                color = pnlTint(summary.totalPnl),
            )
        }
    }
}

@Composable
private fun SummaryStat(
    value: String,
    label: String,
    color: androidx.compose.ui.graphics.Color,
) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary, maxLines = 1)
    }
}

@Composable
private fun pnlTint(value: Double): androidx.compose.ui.graphics.Color {
    val c = Cp.colors
    return when {
        value > 0 -> c.success
        value < 0 -> c.error
        else -> c.labelSecondary
    }
}

@Composable
private fun OpenJournalRow(
    p: Position,
    mark: Double?,
    now: Long,
) {
    val c = Cp.colors
    val pnl = openPnl(p, mark)
    val duration = hoursMinutes(openMinutes(p.openedAt, now))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.page, vertical = Space.xs)
            .clip(Radius.lg)
            .background(c.bgLayer2)
            .hairline(Radius.lg, c.border)
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(p.symbol, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            SideBadge(p.side)
            Spacer(Modifier.weight(1f))
            if (p.pendingUntil == null) {
                Text(duration, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
            }
        }
        if (p.pendingUntil != null) {
            EntryDeadline(p.pendingUntil, now)
        }
        val levels =
            if (mark != null && p.pendingUntil == null) {
                stringResource(R.string.futures_journal_entry_mark, fmtPrice(p.entry), fmtPrice(mark))
            } else {
                fmtPrice(p.entry)
            }
        Text(levels, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        if (pnl != null) {
            val rText = unrealizedR(p, pnl)?.let { " · " + fmtR(it) }.orEmpty()
            Text(
                signedCents(pnl) + " USDT" + rText,
                style = MaterialTheme.typography.labelLarge,
                color = pnlTint(pnl),
            )
        }
    }
}

@Composable
private fun ClosedJournalRow(
    position: Position,
    expanded: Boolean,
    lesson: Lesson?,
    onToggle: () -> Unit,
    onShowLesson: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.page, vertical = Space.xs)
            .clip(Radius.lg)
            .background(c.bgLayer2)
            .hairline(Radius.lg, if (expanded) c.accent else c.border)
            .clickable(onClickLabel = position.symbol, role = Role.Button, onClick = onToggle)
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(position.symbol, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            SideBadge(position.side)
            Spacer(Modifier.weight(1f))
            exitReasonLabel(position.exitReason)?.let { label ->
                Text(label, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
            }
        }
        val exit = position.exit
        if (exit != null) {
            Text(
                stringResource(R.string.futures_journal_entry_mark, fmtPrice(position.entry), fmtPrice(exit)),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        val pnl = position.pnl
        val r = position.r
        if (pnl != null && r != null) {
            Text(
                signedCents(pnl) + " USDT · " + fmtR(r),
                style = MaterialTheme.typography.labelLarge,
                color = pnlTint(pnl),
            )
        } else {
            Text(
                stringResource(R.string.futures_position_closed_unknown),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        if (expanded) {
            ClosedJournalDetail(position, lesson, onShowLesson)
        }
    }
}

@Composable
private fun exitReasonLabel(reason: ExitReason?): String? =
    when (reason) {
        ExitReason.TP -> stringResource(R.string.futures_journal_exit_tp)
        ExitReason.STOP -> stringResource(R.string.futures_journal_exit_stop)
        ExitReason.MANUAL -> stringResource(R.string.futures_journal_exit_manual)
        ExitReason.LIQUIDATION_GUARD -> stringResource(R.string.futures_journal_exit_liquidated)
        ExitReason.TIME -> stringResource(R.string.futures_journal_exit_time)
        ExitReason.INVALIDATION -> stringResource(R.string.futures_journal_exit_invalidation)
        ExitReason.MOMENTUM -> stringResource(R.string.futures_journal_exit_momentum)
        null -> null
    }

@Composable
private fun ClosedJournalDetail(
    position: Position,
    lesson: Lesson?,
    onShowLesson: () -> Unit,
) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        val lines =
            buildList {
                humanSetup(position.setup).takeIf { it.isNotEmpty() }?.let { setup ->
                    add(stringResource(R.string.futures_journal_expanded_setup, setup))
                }
                add(
                    stringResource(
                        R.string.futures_journal_expanded_levels,
                        fmtPrice(position.stop),
                        fmtPrice(position.tp),
                    ),
                )
                plannedRr(position)?.let { rr ->
                    add(stringResource(R.string.futures_journal_expanded_rr, fmt2(rr)))
                }
            }
        lines.forEach { line ->
            Text(line, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        if (position.triggeredRules.isNotEmpty()) {
            Text(
                stringResource(R.string.futures_journal_expanded_gates),
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
                position.triggeredRules.forEach { rule ->
                    Text(
                        rule,
                        Modifier
                            .clip(Radius.sm)
                            .background(c.bgModule)
                            .padding(horizontal = Space.sm, vertical = Space.xxs),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelSecondary,
                    )
                }
            }
        }
        if (lesson != null) {
            Text(
                stringResource(R.string.futures_journal_lesson_link),
                Modifier
                    .heightIn(min = Space.touch)
                    .clickable(role = Role.Button, onClick = onShowLesson)
                    .padding(vertical = Space.xxs),
                style = MaterialTheme.typography.labelLarge,
                color = c.accentText,
            )
        }
    }
}

private const val MINUTES_PER_HOUR = 60L

/** "5 sa 12 dk"; without the hours when there are none. */
@Composable
private fun hoursMinutes(minutes: Long): String =
    if (minutes >= MINUTES_PER_HOUR) {
        stringResource(R.string.futures_journal_open_duration_hm, minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
    } else {
        stringResource(R.string.futures_journal_open_duration_m, minutes)
    }
