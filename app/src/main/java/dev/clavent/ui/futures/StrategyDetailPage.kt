package dev.clavent.ui.futures

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyScore
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyTrade
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import java.util.Locale

/** One strategy: the verdict and what it rests on, its three stages, what it does, its live trades and its story. */
@Composable
internal fun StrategyDetailPage(
    line: StrategyLine,
    onBack: () -> Unit,
    onRetire: () -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    val strategy = line.strategy
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            strategy.name,
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = Space.page, end = Space.page, top = Space.sm, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            VerdictCard(line)
            line.race?.let { RaceCard(line.strategy, it) }
            StagesCard(line)
            RuleCard(line)
            if (strategy.status != StrategyStatus.REFUSED) TradesCard(line)
            Block(stringResource(R.string.strategy_story)) {
                val steps = strategy.steps.sortedByDescending { it.at }
                steps.forEachIndexed { i, step -> DiaryRow(DiaryEntry(strategy, step), last = i == steps.lastIndex) }
            }
            PageNote(stringResource(R.string.strategy_r_note))
            if (strategy.active) {
                CpButton(stringResource(R.string.strategy_retire), { asking = true }, Modifier.fillMaxWidth(), primary = false)
            }
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.strategy_retire_title, strategy.name)) },
            text = { Text(stringResource(R.string.strategy_retire_text)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onRetire()
                }) { Text(stringResource(R.string.strategy_retire)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.strategy_retire_keep)) } },
        )
    }
}

@Composable
private fun Block(
    title: String?,
    content: @Composable () -> Unit,
) = GroupCard {
    Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (title != null) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        }
        Column { content() }
    }
}

@Composable
private fun VerdictCard(line: StrategyLine) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val strategy = line.strategy
    GroupCard {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            StatusChip(strategy.status)
            Text(
                stringResource(
                    when (strategy.status) {
                        StrategyStatus.PROVEN -> R.string.strategy_verdict_proven
                        StrategyStatus.TRIAL -> if (line.race != null) R.string.race_verdict else R.string.strategy_verdict_trial
                        StrategyStatus.REFUSED -> R.string.strategy_verdict_failed
                        StrategyStatus.RETIRED -> R.string.strategy_verdict_retired
                    },
                ),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                color = c.labelPrimary,
            )
            strategy.steps.lastOrNull()?.let {
                Text(strategyStepWhy(LocalContext.current, it), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            }
            val error = line.evidence.error
            // A racing variant is not up for a proof yet; its own card below shows what decides.
            if (strategy.active && line.race == null && error != null && line.needed != null) {
                val proven = strategy.status == StrategyStatus.PROVEN
                Text(
                    stringResource(
                        if (strategy.lineage == null && line.live.trades < StrategyJudge.WINDOW) R.string.strategy_gauge_both else R.string.strategy_gauge_live,
                    ),
                    Modifier.padding(top = Space.sm),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
                LuckGauge(line.evidence.avgR, error, line.needed)
                Text(
                    stringResource(if (proven) R.string.strategy_gauge_keep else R.string.strategy_gauge_need, fmtR(line.needed, locale)),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                )
            }
        }
    }
}

@Composable
private fun StagesCard(line: StrategyLine) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val exam = line.strategy.exam
    // A failed exam never goes live, so the third column would stay empty for good.
    val wentLive = line.strategy.status != StrategyStatus.REFUSED
    Block(stringResource(R.string.strategy_stages)) {
        val parts =
            listOf(CurvePart(exam.practiceCurve, c.borderStrong), CurvePart(exam.sealedCurve, c.labelTertiary)) +
                if (wentLive) listOf(CurvePart(line.liveCurve, c.accent)) else emptyList()
        StrategyCurve(
            parts,
            stringResource(
                R.string.strategy_curve_stages,
                fmtR(exam.practice.totalR, locale),
                fmtR(exam.sealed.totalR, locale),
                fmtR(line.live.totalR, locale),
            ),
            height = 120.dp,
        )
        ScoreTable(exam.practice, exam.sealed, line.live.takeIf { wentLive }, locale)
        exam.diagnostics?.let { report ->
            val style = MaterialTheme.typography.bodySmall
            report.points?.let {
                Text(stringResource(R.string.strategy_points, it), Modifier.padding(top = Space.md), style = MaterialTheme.typography.titleSmall)
            }
            report.stress?.let {
                Text(
                    stringResource(
                        R.string.strategy_stress,
                        it.runs,
                        wholePercent(it.losingShare, locale),
                        fmtR(-it.drawdown95R, locale),
                        it.losingStreak95Days,
                    ),
                    style = style,
                )
            }
            report.execution.forEach { scenario ->
                val title =
                    when (scenario.name) {
                        "OUTAGE" -> R.string.lab_outage
                        "CRASH" -> R.string.lab_crash
                        else -> R.string.lab_liquidity
                    }
                Text(
                    stringResource(
                        R.string.lab_execution,
                        stringResource(title),
                        fmtR(scenario.avgNetRPerAttempt, locale),
                        wholePercent(scenario.avgFilledShare, locale),
                        scenario.partial,
                        scenario.missed,
                    ),
                    style = style,
                )
            }
            val folds = report.folds.filter { it.trades > 0 }
            if (folds.isNotEmpty()) {
                Text(
                    stringResource(R.string.strategy_forward, folds.count { it.totalR > 0 }, folds.size, fmtR(folds.sumOf { it.totalR }, locale)),
                    style = style,
                )
            }
            report.links.firstOrNull()?.let {
                Text(
                    stringResource(R.string.strategy_link, coinName(it.first), coinName(it.second), "%.2f".format(locale, it.correlation), it.bars),
                    style = style,
                )
            }
        }
        Text(
            stringResource(R.string.strategy_stages_note, yearDateText(exam.from, locale), yearDateText(exam.to, locale)),
            Modifier.padding(top = Space.md),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
    }
}

@Composable
private fun ScoreTable(
    practice: StrategyScore,
    exam: StrategyScore,
    live: StrategyScore?,
    locale: Locale,
) {
    fun cells(text: (StrategyScore) -> String) = listOfNotNull(practice, exam, live).map { if (it.trades == 0) "–" else text(it) }
    TableRow(
        "",
        listOfNotNull(
            stringResource(R.string.strategy_stage_practice),
            stringResource(R.string.strategy_stage_exam),
            live?.let { stringResource(R.string.strategy_stage_live) },
        ),
        head = true,
    )
    TableRow(stringResource(R.string.strategy_row_trades), cells { "${it.trades}" })
    TableRow(stringResource(R.string.strategy_row_average), cells { fmtR(it.avgR, locale) })
    if (listOfNotNull(practice, exam, live).any { it.entryDays > 0 }) {
        TableRow(stringResource(R.string.strategy_days), cells { it.entryDays.takeIf { n -> n > 0 }?.toString() ?: "–" })
        TableRow(stringResource(R.string.strategy_robust), cells { it.withoutBestDayR?.let { r -> fmtR(r, locale) } ?: "–" })
    }
    TableRow(stringResource(R.string.strategy_row_wins), cells { wholePercent(it.winRate, locale) })
    TableRow(stringResource(R.string.strategy_row_drop), cells { "%.1fR".format(locale, it.maxDrawdownR) })
}

@Composable
private fun TableRow(
    label: String,
    cells: List<String>,
    head: Boolean = false,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1.25f), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        cells.forEachIndexed { i, text ->
            val live = i == 2
            Text(
                text,
                Modifier.weight(1f),
                style = if (head) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color =
                    if (live && head) {
                        c.accentText
                    } else if (live) {
                        c.labelPrimary
                    } else {
                        c.labelSecondary
                    },
                textAlign = TextAlign.End,
            )
        }
    }
    HorizontalDivider(color = c.border)
}

@Composable
private fun RuleCard(line: StrategyLine) {
    val c = Cp.colors
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val strategy = line.strategy
    val plan = strategy.plan
    var open by rememberSaveable { mutableStateOf(false) }
    Block(stringResource(R.string.strategy_what)) {
        line.parent?.let { VariantOf(line, it) }
        Text(strategy.how, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
        Text(
            stringResource(R.string.strategy_market, candlesText(context, plan.timeframe), strategy.symbols.joinToString(", ", transform = ::coinName)),
            Modifier.padding(top = Space.xs, bottom = Space.md),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
        ExitLadder(
            plan.targetR,
            stringResource(R.string.strategy_target, "+" + factorText(plan.targetR, locale) + "R"),
            stringResource(R.string.strategy_entry),
            stringResource(R.string.strategy_stop, "-1R"),
        )
        Text(
            stringResource(R.string.strategy_stop_note, factorText(plan.stopAtr, locale)) + " " +
                stringResource(R.string.strategy_time_exit, holdText(context, plan)) + ".",
            Modifier.padding(top = Space.sm),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
        )
        if (plan.adaptiveExits) {
            Text(stringResource(R.string.strategy_adaptive), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        if (plan.regimes.isNotEmpty()) {
            Text(
                stringResource(R.string.race_regimes, plan.regimes.mapNotNull { regimeText(context, it) }.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        if (strategy.idea.isNotBlank()) {
            Text(
                stringResource(R.string.strategy_idea),
                Modifier.padding(top = Space.lg, bottom = Space.xs),
                style = MaterialTheme.typography.titleSmall,
                color = c.labelPrimary,
            )
            Text(strategy.idea, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        }
        Row(
            Modifier.fillMaxWidth().padding(top = Space.sm).heightIn(min = Space.touch)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.strategy_rule)) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.strategy_rule), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            Icon(CpIcons.ChevronDown, null, Modifier.size(18.dp).rotate(if (open) 180f else 0f), tint = c.labelTertiary)
        }
        if (open) {
            plan.long?.let { RuleText("long: $it") }
            plan.short?.let { RuleText("short: $it") }
        }
    }
}

@Composable
private fun TradesCard(line: StrategyLine) {
    val c = Cp.colors
    var all by rememberSaveable { mutableStateOf(false) }
    val trades = remember(line.trades) { line.trades.sortedByDescending { it.open } }
    Block(stringResource(R.string.strategy_live_trades)) {
        if (trades.isEmpty()) {
            Text(stringResource(R.string.strategy_live_none), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            return@Block
        }
        val shown = if (all) trades else trades.take(TRADES_SHOWN)
        shown.forEachIndexed { i, trade ->
            if (i > 0) HorizontalDivider(color = c.border)
            TradeRow(trade)
        }
        if (trades.size > shown.size) {
            CpButton(
                stringResource(R.string.strategy_trades_all, trades.size),
                { all = true },
                Modifier.fillMaxWidth().padding(top = Space.sm),
                primary = false,
            )
        }
    }
}

@Composable
private fun TradeRow(trade: StrategyTrade) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).padding(vertical = Space.sm).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(coinName(trade.symbol) + " " + sideText(trade.side), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            val context = LocalContext.current
            val state = listOfNotNull(tradeStateText(context, trade), regimeText(context, trade.regime)).joinToString(" · ")
            Text(state, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        if (trade.open || trade.counts) {
            Text(fmtR(trade.r, locale), style = MaterialTheme.typography.titleMedium, color = gainTone(trade.r))
        }
    }
}

private const val TRADES_SHOWN = 5
