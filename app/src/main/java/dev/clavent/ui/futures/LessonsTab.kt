package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import dev.clavent.R
import dev.clavent.futures.DecisionReport
import dev.clavent.futures.GateScoreRow
import dev.clavent.futures.GateScoreVerdict
import dev.clavent.futures.GateScorecard
import dev.clavent.futures.Kind
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.LessonUsage
import dev.clavent.futures.MissedOpportunities
import dev.clavent.futures.Position
import dev.clavent.futures.Proposal
import dev.clavent.futures.RuleMode
import dev.clavent.futures.SetupScorecard
import dev.clavent.futures.Stats
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import java.util.Locale

internal val RULE_NAME_RES =
    mapOf(
        "R1" to R.string.futures_rule_name_r1,
        "R2" to R.string.futures_rule_name_r2,
        "R4" to R.string.futures_rule_name_r4,
        "R5" to R.string.futures_rule_name_r5,
        "R6" to R.string.futures_rule_name_r6,
        "R7a" to R.string.futures_rule_name_r7a,
        "R7b" to R.string.futures_rule_name_r7b,
        "R8a" to R.string.futures_rule_name_r8a,
        "R8b" to R.string.futures_rule_name_r8b,
        "R9" to R.string.futures_rule_name_r9,
        "H1" to R.string.futures_rule_name_h1,
        "H2" to R.string.futures_rule_name_h2,
        "H3" to R.string.futures_rule_name_h3,
        "H4" to R.string.futures_rule_name_h4,
        "H5" to R.string.futures_rule_name_h5,
        "H6" to R.string.futures_rule_name_h6,
    )

/**
 * Dersler (Stitch 57b): per-kind equity curve with axes, the setup scorecard, the gate scorecard
 * ("how right is each rule as a block") and the distilled one-sentence lessons with their evidence
 * and how often a proposal relied on them. Raw notes stay one tap away, cleaned of ids and timestamps.
 */
@Composable
fun LessonsTab(
    lessons: List<Lesson>,
    rules: List<LearnedRule>,
    positions: List<Position>,
    proposals: List<Proposal>,
    actions: LessonsActions,
) {
    var kindName by rememberSaveable { mutableStateOf<String?>(null) }
    var modeName by rememberSaveable { mutableStateOf(CurveMode.USDT.name) }
    var rawOpen by rememberSaveable { mutableStateOf(false) }
    val kind =
        kindName?.let { runCatching { Kind.valueOf(it) }.getOrNull() } ?: defaultLessonKind(positions)
    val mode = runCatching { CurveMode.valueOf(modeName) }.getOrDefault(CurveMode.USDT)
    val counts = remember(positions) { lessonKindCounts(positions) }
    val usage = remember(proposals) { LessonUsage.counts(proposals, emptyList()) }
    val distilled =
        remember(lessons, kind, actions.highlightTradeId) {
            distilledOrder(lessons.filter { it.kind == kind }, actions.highlightTradeId)
        }
    val report =
        remember(positions, proposals, lessons, kind) {
            DecisionReport.build(positions, proposals, lessons, kind, System.currentTimeMillis())
        }
    val setups = remember(positions, kind) { Stats.setupScorecard(positions, kind) }
    val missed =
        remember(positions, proposals) {
            val account = positions.map { it.contextId }.distinct().singleOrNull()
            account?.let { MissedOpportunities.report(positions, proposals, it, System.currentTimeMillis()) }
        }
    val gates = remember(lessons, kind) { GateScorecard.score(lessons, kind) }
    LazyColumn(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        if (lessonsEmpty(lessons, rules, positions)) {
            item {
                Text(
                    stringResource(R.string.futures_lessons_empty),
                    Modifier.padding(Space.md),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelSecondary,
                )
            }
            return@LazyColumn
        }
        item { LessonsKindChips(counts, kind) { kindName = it.name } }
        if (report != null) item { DecisionReportCard(report) }
        if (missed != null && (kind == Kind.PAPER || kind == Kind.SHADOW)) {
            item {
                CardColumn {
                    Text(stringResource(R.string.missed_title), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
                    val total = missed.total
                    Text(
                        stringResource(R.string.missed_numbers, total.trades, total.missedWins, total.avoidedLosses, total.targets, total.stops),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Cp.colors.labelPrimary,
                    )
                    missed.groups.take(5).forEach { row ->
                        val reason =
                            when (row.reason) {
                                "SKIPPED" -> stringResource(R.string.missed_skipped)
                                "EXPIRED" -> stringResource(R.string.missed_expired)
                                else -> row.reason
                            }
                        Text(
                            stringResource(R.string.missed_group, reason, row.trades, fmtR(row.avgR)),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                    Text(stringResource(R.string.missed_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                }
            }
        }
        item { CurveSection(kind, positions, mode) { modeName = it.name } }
        if (setups.isNotEmpty()) {
            item { CockpitSection(stringResource(R.string.futures_lessons2_setups_title)) }
            item { SetupsCard(setups) }
        }
        if (gates.isNotEmpty()) {
            item { CockpitSection(stringResource(R.string.futures_lessons2_gates_title)) }
            item { GatesCard(gates, rules, actions) }
        }
        item { CockpitSection(stringResource(R.string.futures_lessons2_distilled_title)) }
        distilledItems(distilled, positions, usage, actions.highlightTradeId)
        rawNotesItems(distilled, rawOpen) { rawOpen = !rawOpen }
    }
}

@Composable
internal fun CardColumn(
    highlighted: Boolean = false,
    margin: Dp = Space.page,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = margin, vertical = Space.xs)
            .clip(Radius.lg)
            .background(c.bgLayer2)
            .hairline(Radius.lg, if (highlighted) c.accent else c.border)
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) { content() }
}

@Composable
private fun GatesCard(
    rows: List<GateScoreRow>,
    rules: List<LearnedRule>,
    actions: LessonsActions,
) {
    CardColumn {
        rows.forEach { row ->
            GateRuleRow(
                row = row,
                learned = rules.firstOrNull { it.id == row.rule },
                actions = actions,
            )
        }
    }
}

@Composable
private fun GateRuleRow(
    row: GateScoreRow,
    learned: LearnedRule?,
    actions: LessonsActions,
) {
    val c = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(row.rule, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            Text(
                gateRuleName(row.rule, learned),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 1,
            )
            VerdictPill(row.verdict)
        }
        GateBar(row)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shareText =
                if (row.blockTotal == 0) {
                    stringResource(R.string.futures_lessons2_gate_no_block)
                } else {
                    stringResource(R.string.futures_lessons2_gate_block_right, row.rightAsBlock, row.blockTotal)
                }
            Text(
                shareText,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
            if (row.verdict == GateScoreVerdict.DEMOTE_SUGGESTED && learned?.mode == RuleMode.BLOCK) {
                CpButton(
                    stringResource(R.string.futures_lessons2_propose),
                    { actions.onProposeDemote(row) },
                    Modifier.heightIn(min = Space.touch),
                    primary = false,
                )
            }
        }
        learned?.let { rule ->
            TextButton(
                onClick = { actions.onDeleteRule(rule) },
                modifier = Modifier.heightIn(min = Space.touch),
            ) {
                Text(stringResource(R.string.futures_delete))
            }
        }
    }
}

@Composable
private fun VerdictPill(verdict: GateScoreVerdict) {
    val c = Cp.colors
    val (label, tint) =
        when (verdict) {
            GateScoreVerdict.GOOD -> stringResource(R.string.futures_lessons2_verdict_good) to c.success
            GateScoreVerdict.DEMOTE_SUGGESTED -> stringResource(R.string.futures_lessons2_verdict_demote) to c.error
            GateScoreVerdict.NEED_DATA -> stringResource(R.string.futures_lessons2_verdict_need_data) to c.labelTertiary
        }
    Text(
        label,
        Modifier
            .clip(Radius.sm)
            .background(tint.copy(alpha = 0.16f))
            .padding(horizontal = Space.sm, vertical = Space.xxs),
        style = MaterialTheme.typography.labelSmall,
        color = tint,
        maxLines = 1,
    )
}

@Composable
private fun GateBar(row: GateScoreRow) {
    val c = Cp.colors
    val share = gateBlockShare(row)
    Box(
        Modifier
            .fillMaxWidth()
            .height(Space.sm)
            .clip(Radius.sm)
            .background(if (share == null) c.bgModule else c.error.copy(alpha = 0.25f)),
    ) {
        if (share != null) {
            Box(
                Modifier
                    .fillMaxWidth(share.toFloat())
                    .fillMaxHeight()
                    .clip(Radius.sm)
                    .background(c.success),
            )
        }
    }
}

@Composable
private fun gateRuleName(
    code: String,
    learned: LearnedRule?,
): String = learned?.text ?: RULE_NAME_RES[code]?.let { stringResource(it) } ?: code

/**
 * Localized fragments of the progress-chart spoken summary.
 * Resolved by the caller so [progressChartSummary] stays pure.
 */
internal data class ProgressChartLabels(
    val empty: String,
    val summary: String,
    val trendUp: String,
    val trendDown: String,
    val trendFlat: String,
)

/**
 * The cumulative P&L line as a sentence: what it shows, how many trades it plots, the lowest
 * and highest values, the latest value and the trend from the first point to the last.
 * [points] are the values exactly as plotted, including the initial 0.0; with no points
 * only the empty text is spoken.
 */
internal fun progressChartSummary(
    points: List<Double>,
    labels: ProgressChartLabels,
    locale: Locale = Locale.getDefault(),
): String {
    if (points.isEmpty()) return labels.empty
    val trend =
        when {
            points.last() > points.first() -> labels.trendUp
            points.last() < points.first() -> labels.trendDown
            else -> labels.trendFlat
        }
    return String.format(
        locale,
        labels.summary,
        (points.size - 1).coerceAtLeast(0),
        signedCents(points.min(), locale),
        signedCents(points.max(), locale),
        signedCents(points.last(), locale),
        trend,
    )
}

@Composable
private fun DecisionReportCard(report: DecisionReport) {
    CardColumn {
        Text(stringResource(R.string.audit_title), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        Text(
            stringResource(R.string.audit_sample, report.reviewed, report.excluded),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        val groups =
            listOf(
                R.string.audit_above to report.above,
                R.string.audit_below to report.below,
                R.string.audit_cited to report.cited,
                R.string.audit_skipped to report.skipped,
            )
        for ((title, stats) in groups) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
                val value =
                    when {
                        stats.trades == 0 -> stringResource(R.string.audit_none)
                        stats.trades < SetupScorecard.MIN_TRADES ->
                            stringResource(R.string.audit_few, stats.trades)
                        else -> stringResource(R.string.audit_avg, stats.trades, fmtR(stats.avgR))
                    }
                Text(value, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
        }
        Text(stringResource(R.string.audit_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}
