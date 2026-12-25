package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyLab
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyWorkshop
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.RowIcon
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.ThinkingDots
import dev.clavent.ui.theme.page

internal class StrategyActions(
    val onBack: () -> Unit,
    val onOpen: (String) -> Unit,
    val onSearch: () -> Unit,
    val onScan: () -> Unit,
)

/** ADR-0080: the strategies Clavent invented, how they do on live prices, and its notebook of what it tried. */
@Composable
internal fun StrategiesPage(
    board: StrategyBoard,
    workshop: StrategyWorkshop.State,
    bench: StrategyLab.Bench?,
    scanning: Boolean,
    actions: StrategyActions,
) {
    val working = workshop is StrategyWorkshop.State.Working
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(R.string.strategies_title),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), actions.onBack, tint = Cp.colors.labelPrimary) },
            actions = {
                if (!board.empty && !working) {
                    CpIconButton(CpIcons.Sparkles, stringResource(R.string.strategy_search), actions.onSearch, tint = Cp.colors.accentText)
                }
            },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = Space.page, end = Space.page, top = Space.sm, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            if (board.empty) FirstRun(working) else MonthHero(board)
            WorkshopCard(workshop, bench, actions.onSearch)
            if (!scanning && !board.empty) {
                GroupCard {
                    CardNote(stringResource(R.string.strategy_scan_off), color = Cp.colors.labelSecondary)
                    ActionRow(stringResource(R.string.strategy_scan_on), CpIcons.Play, onClick = actions.onScan)
                }
            }
            if (!board.empty) Funnel(board)
            if (board.active.isNotEmpty()) {
                PageHeading(stringResource(R.string.strategy_active))
                board.active.forEach { line ->
                    key(line.strategy.id) { StrategyCard(line) { actions.onOpen(line.strategy.id) } }
                }
            }
            if (board.diary.isNotEmpty()) {
                PageHeading(stringResource(R.string.strategy_diary))
                Diary(board.diary, actions.onOpen)
                PageNote(stringResource(R.string.strategy_r_note))
            }
        }
        if (board.empty && workshop is StrategyWorkshop.State.Idle) {
            CpButton(stringResource(R.string.strategy_search_first), actions.onSearch, Modifier.fillMaxWidth().padding(Space.page))
        }
    }
}

@Composable
private fun PageHeading(text: String) =
    Text(
        text,
        Modifier.padding(top = Space.sm).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = Cp.colors.labelPrimary,
    )

/** The last 30 days of every strategy, retired ones too, so dropping the losers never makes it look better. */
@Composable
private fun MonthHero(board: StrategyBoard) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.strategy_month), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        if (board.month.trades == 0) {
            Text(stringResource(R.string.strategy_month_none), style = MaterialTheme.typography.headlineMedium, color = c.labelPrimary)
            Text(stringResource(R.string.strategy_month_none_text), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            return@Column
        }
        val total = fmtR(board.month.totalR, locale)
        Text(total, style = MaterialTheme.typography.displayMedium, color = gainTone(board.month.totalR))
        Text(
            stringResource(
                R.string.strategy_month_detail,
                pluralStringResource(R.plurals.strategy_trades, board.month.trades, board.month.trades),
                wholePercent(board.month.winRate, locale),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        StrategyCurve(
            listOf(CurvePart(board.monthCurve, c.accent)),
            stringResource(R.string.strategy_curve_month, total),
            Modifier.padding(top = Space.sm),
            height = 136.dp,
            fill = true,
        )
        Row {
            Text(
                evidenceDateText(board.monthFrom, locale),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
            )
            Text(stringResource(R.string.strategy_today), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
        }
    }
}

/** How many ideas it took: the exams that failed stay in the count. */
@Composable
private fun Funnel(board: StrategyBoard) {
    val c = Cp.colors
    val steps =
        listOf(
            R.string.strategy_funnel_exams to board.exams,
            R.string.strategy_funnel_passed to board.passed,
            R.string.strategy_funnel_proven to board.proven,
        )
    GroupCard {
        Row(Modifier.fillMaxWidth().padding(vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
            steps.forEachIndexed { i, (label, count) ->
                if (i > 0) Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp), tint = c.labelTertiary)
                val proven = i == steps.lastIndex && count > 0
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$count", style = MaterialTheme.typography.headlineSmall, color = if (proven) c.accentText else c.labelPrimary)
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (proven) c.accentText else c.labelSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** What the agent is doing in its workshop right now, rule by rule; or that the last search broke off. */
@Composable
private fun WorkshopCard(
    state: StrategyWorkshop.State,
    bench: StrategyLab.Bench?,
    onRetry: () -> Unit,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    when (state) {
        StrategyWorkshop.State.Idle -> Unit
        is StrategyWorkshop.State.Failed ->
            GroupCard {
                CardNote(stringResource(R.string.strategy_failed), color = c.labelSecondary)
                ActionRow(stringResource(R.string.strategy_retry), CpIcons.Refresh, onClick = onRetry)
            }
        is StrategyWorkshop.State.Working ->
            GroupCard {
                Row(Modifier.fillMaxWidth().padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    RowIcon(CpIcons.Sparkles)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.strategy_working),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                color = c.labelPrimary,
                            )
                            ThinkingDots(color = c.accent)
                        }
                        Text(
                            when {
                                bench == null -> stringResource(R.string.strategy_working_start)
                                bench.score.trades == 0 -> stringResource(R.string.strategy_working_try_none, bench.tries)
                                else -> stringResource(R.string.strategy_working_try, bench.tries, fmtR(bench.score.avgR, locale))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelSecondary,
                        )
                        bench?.let { RuleText(listOfNotNull(it.code.plan.long, it.code.plan.short).joinToString("\n"), maxLines = 3) }
                    }
                }
            }
    }
}

@Composable
private fun FirstRun(working: Boolean) {
    val c = Cp.colors
    GroupCard { Box(Modifier.padding(Space.lg)) { SealedHistoryPicture() } }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(R.string.strategy_empty_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            color = c.labelPrimary,
        )
        Text(stringResource(R.string.strategy_empty_text), style = MaterialTheme.typography.bodyLarge, color = c.labelSecondary)
    }
    if (working) return
    val steps =
        listOf(
            Triple(CpIcons.Edit, R.string.strategy_step_write, R.string.strategy_step_write_text),
            Triple(CpIcons.Lock, R.string.strategy_step_exam, R.string.strategy_step_exam_text),
            Triple(CpIcons.Chart, R.string.strategy_step_live, R.string.strategy_step_live_text),
        )
    GroupCard {
        Column(Modifier.padding(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.sm)) {
            steps.forEachIndexed { i, (icon, title, text) ->
                TimelineNode(icon, c.accentText, last = i == steps.lastIndex) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
                    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(CpIcons.Fingerprint, null, Modifier.size(18.dp), tint = c.labelTertiary)
        Text(stringResource(R.string.strategy_order_note), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
    }
}

@Composable
private fun Diary(
    entries: List<DiaryEntry>,
    onOpen: (String) -> Unit,
) {
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all) entries else entries.take(DIARY_SHOWN)
    Column {
        shown.forEachIndexed { i, entry ->
            DiaryRow(entry, last = i == shown.lastIndex) { onOpen(entry.strategy.id) }
        }
        if (entries.size > shown.size) {
            CpButton(
                stringResource(R.string.strategy_diary_more),
                { all = true },
                Modifier.fillMaxWidth().padding(top = Space.sm),
                primary = false,
            )
        }
    }
}

@Composable
private fun StrategyCard(
    line: StrategyLine,
    onOpen: () -> Unit,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val strategy = line.strategy
    GroupCard(Modifier.clickable(role = Role.Button, onClickLabel = strategy.name, onClick = onOpen)) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(strategy.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
                StatusChip(strategy.status)
            }
            line.parent?.let { VariantOf(line, it) }
            Text(strategy.how, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            Row(Modifier.padding(top = Space.xs)) {
                Text(
                    stringResource(R.string.strategy_curve_exam),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
                Text(stringResource(R.string.strategy_curve_live), style = MaterialTheme.typography.labelSmall, color = c.accentText)
            }
            StrategyCurve(
                listOf(CurvePart(strategy.exam.sealedCurve, c.labelTertiary), CurvePart(line.liveCurve, c.accent)),
                stringResource(R.string.strategy_curve_card, fmtR(strategy.exam.sealed.totalR, locale), fmtR(line.live.totalR, locale)),
            )
            if (line.live.trades > 0) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Figure(stringResource(R.string.strategy_avg), fmtR(line.live.avgR, locale))
                    Figure(stringResource(R.string.strategy_wins), wholePercent(line.live.winRate, locale))
                    Figure(stringResource(R.string.strategy_count), "${line.live.trades}")
                }
            }
            LiveState(line)
        }
    }
}

@Composable
private fun Figure(
    label: String,
    value: String,
) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(value, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
    Text(label, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
}

/** The trades it holds now, and for a trial how far its verdict is. */
@Composable
private fun LiveState(line: StrategyLine) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    line.open.take(OPEN_SHOWN).forEach { trade ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.strategy_open_trade, coinName(trade.symbol), sideText(trade.side)),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelPrimary,
            )
            Text(fmtR(trade.r, locale), style = MaterialTheme.typography.titleSmall, color = gainTone(trade.r))
        }
    }
    if (line.race != null) {
        RaceState(line.race)
    } else if (line.strategy.status == StrategyStatus.TRIAL) {
        Segments(line.live.trades, StrategyJudge.MIN_LIVE)
        Text(
            if (line.left == 0) {
                stringResource(R.string.strategy_undecided)
            } else {
                pluralStringResource(R.plurals.strategy_left, line.left, line.left)
            },
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
        )
    } else if (line.open.isEmpty()) {
        Text(stringResource(R.string.strategy_waits), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
    }
}

private const val DIARY_SHOWN = 5
private const val OPEN_SHOWN = 3
