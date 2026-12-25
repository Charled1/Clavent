package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.GateScoreRow
import dev.clavent.futures.Kind
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.LessonConfidence
import dev.clavent.futures.LessonText
import dev.clavent.futures.Lessons
import dev.clavent.futures.Position
import dev.clavent.futures.SetupScoreRow
import dev.clavent.futures.SetupScorecard
import dev.clavent.futures.Summary
import dev.clavent.futures.TradeReview
import dev.clavent.futures.displaySummary
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private const val CONFIDENCE_DOTS = 3

/** Callbacks and the linked-trade highlight the lessons screen needs from its host. */
data class LessonsActions(
    val onDeleteRule: (LearnedRule) -> Unit,
    val onProposeDemote: (GateScoreRow) -> Unit,
    val highlightTradeId: String? = null,
)

@Composable
internal fun LessonsKindChips(
    counts: Map<Kind, Int>,
    kind: Kind,
    onKind: (Kind) -> Unit,
) {
    Row(
        Modifier.padding(horizontal = Space.page, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT).forEach { chipKind ->
            CpFilterChip(
                selected = chipKind == kind,
                onClick = { onKind(chipKind) },
                label = stringResource(R.string.futures_rule_stats, stringResource(tradeKindLabel(chipKind)), counts[chipKind] ?: 0),
            )
        }
    }
}

@Composable
internal fun SetupsCard(rows: List<SetupScoreRow>) {
    CardColumn {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                stringResource(R.string.futures_lessons2_col_setup),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = Cp.colors.labelTertiary,
            )
            SetupHeader(R.string.futures_lessons2_col_n)
            SetupHeader(R.string.futures_lessons2_col_win)
            SetupHeader(R.string.futures_lessons2_col_avg_r)
            SetupHeader(R.string.futures_lessons2_col_expectancy)
        }
        rows.forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        humanSetup(row.setup),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelPrimary,
                        maxLines = 1,
                    )
                    if (row.lowSample) {
                        Spacer(Modifier.width(Space.xxs))
                        Text(
                            stringResource(R.string.futures_lessons2_low_sample),
                            Modifier
                                .clip(Radius.sm)
                                .background(Cp.colors.warnSoft)
                                .padding(horizontal = Space.xxs),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.onWarnSoft,
                            maxLines = 1,
                        )
                    }
                }
                SetupCell(row.trades.toString())
                SetupCell("%.0f%%".format(row.winRate * PERCENT))
                SetupCell(fmtR(row.avgR))
                SetupCell(signedCents(row.expectancy))
            }
        }
    }
}

@Composable
private fun SetupHeader(labelRes: Int) {
    Text(
        stringResource(labelRes),
        Modifier.width(52.dp),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.labelTertiary,
        maxLines = 1,
    )
}

@Composable
private fun SetupCell(value: String) {
    Text(
        value,
        Modifier.width(52.dp),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
        maxLines = 1,
    )
}

/** Distilled lesson cards as lazy items, or the empty note when this kind has no lessons yet. */
internal fun LazyListScope.distilledItems(
    distilled: List<Lesson>,
    positions: List<Position>,
    usage: Map<String, Int>,
    highlightTradeId: String?,
) {
    if (distilled.isEmpty()) {
        item {
            Text(
                stringResource(R.string.futures_lessons2_distilled_empty),
                Modifier.padding(horizontal = Space.page),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
    } else {
        items(distilled, key = { it.id }) { lesson ->
            DistilledCard(
                lesson = lesson,
                positions = positions,
                used = usage[lesson.id] ?: 0,
                highlighted = lesson.tradeId == highlightTradeId,
            )
        }
    }
}

/** The raw-notes footer toggle and, when open, the cleaned raw notes themselves. */
internal fun LazyListScope.rawNotesItems(
    distilled: List<Lesson>,
    rawOpen: Boolean,
    onToggleRaw: () -> Unit,
) {
    item {
        TextButton(
            onClick = onToggleRaw,
            modifier = Modifier.heightIn(min = Space.touch),
        ) {
            Text(stringResource(R.string.futures_lessons2_raw_notes, distilled.size))
        }
    }
    if (rawOpen) {
        items(distilled, key = { "raw-" + it.id }) { lesson ->
            RawNoteRow(lesson)
        }
    }
}

@Composable
private fun DistilledCard(
    lesson: Lesson,
    positions: List<Position>,
    used: Int,
    highlighted: Boolean,
) {
    val c = Cp.colors
    val evidence = remember(lesson, positions) { Lessons.evidence(lesson, positions) }
    val followUp =
        remember(lesson, positions) {
            TradeReview.followUp(lesson, positions)
        }
    CardColumn(highlighted = highlighted) {
        Text(
            lesson.displaySummary(),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
        )
        val tradesText =
            pluralStringResource(R.plurals.futures_lessons2_trades, evidence.trades, evidence.trades)
        val spanText =
            if (evidence.spanDays > 0) {
                val daysText =
                    pluralStringResource(R.plurals.futures_lessons2_days, evidence.spanDays, evidence.spanDays)
                daysText
            } else {
                stringResource(R.string.review_same_day)
            }
        Text(
            if (evidence.trades == 0) {
                stringResource(R.string.review_unverified)
            } else {
                stringResource(R.string.futures_lessons2_evidence_prefix) + " " + tradesText + " · " + spanText
            },
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
        )
        if (evidence.trades > 0) ConfidenceDots(evidence.confidence)
        LessonFollowUp(followUp)
        Text(
            pluralStringResource(R.plurals.futures_lessons2_used, used, used),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
    }
}

@Composable
private fun LessonFollowUp(stats: Summary?) {
    val c = Cp.colors
    if (stats == null) {
        Text(stringResource(R.string.review_none), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        return
    }
    Text(
        stringResource(R.string.review_later, stats.trades),
        style = MaterialTheme.typography.labelLarge,
        color = c.accentText,
    )
    Text(
        stringResource(R.string.review_numbers, fmtR(stats.avgR), signedCents(stats.pnl), fmtR(-stats.maxDrawdownR)),
        style = MaterialTheme.typography.bodyMedium,
        color = c.labelPrimary,
    )
    Text(
        stringResource(if (stats.trades < SetupScorecard.MIN_TRADES) R.string.review_small else R.string.review_context),
        style = MaterialTheme.typography.bodySmall,
        color = c.labelSecondary,
    )
}

@Composable
private fun ConfidenceDots(confidence: LessonConfidence) {
    val c = Cp.colors
    val word =
        stringResource(
            when (confidence) {
                LessonConfidence.LOW -> R.string.futures_lessons2_conf_low
                LessonConfidence.MEDIUM -> R.string.futures_lessons2_conf_medium
                LessonConfidence.HIGH -> R.string.futures_lessons2_conf_high
            },
        )
    val label = stringResource(R.string.futures_lessons2_confidence, word)
    Row(
        Modifier.semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(CONFIDENCE_DOTS) { i ->
            Box(
                Modifier
                    .size(Space.sm)
                    .clip(CircleShape)
                    .background(if (i < confidence.dots) c.accent else c.bgModule),
            )
        }
        Spacer(Modifier.width(Space.xs))
        Text(label, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
    }
}

@Composable
private fun RawNoteRow(lesson: Lesson) {
    CardColumn {
        Text(
            lesson.symbol + " · " + humanSetup(lesson.setup),
            style = MaterialTheme.typography.titleSmall,
            color = Cp.colors.labelPrimary,
        )
        val text = LessonText.clean(lesson.text)
        if (text.isNotBlank()) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        }
        val why = LessonText.clean(lesson.why)
        if (why.isNotBlank()) {
            Text(why, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
    }
}
