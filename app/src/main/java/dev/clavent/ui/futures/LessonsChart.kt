package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.futures.Side
import dev.clavent.futures.Stats
import dev.clavent.futures.TradeMath
import dev.clavent.futures.TradeReview
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The equity-curve card: USDT/R toggle above a chart with axes, a dashed zero line and the last value. */
@Composable
internal fun CurveSection(
    kind: Kind,
    positions: List<Position>,
    mode: CurveMode,
    onMode: (CurveMode) -> Unit,
) {
    val closed = knownClosed(positions.filter { it.kind == kind })
    CardColumn {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.futures_lessons2_curve_title),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = Cp.colors.labelPrimary,
            )
            CpChip(
                stringResource(R.string.futures_lessons2_curve_usdt),
                { onMode(CurveMode.USDT) },
                Modifier.heightIn(min = Space.touch),
                active = mode == CurveMode.USDT,
            )
            Spacer(Modifier.width(Space.xs))
            CpChip(
                stringResource(R.string.futures_lessons2_curve_r),
                { onMode(CurveMode.R) },
                Modifier.heightIn(min = Space.touch),
                active = mode == CurveMode.R,
            )
        }
        if (closed.isEmpty()) {
            Text(
                stringResource(R.string.futures_lessons2_curve_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        } else {
            ProgressChart(kind, closed, mode)
            TradeReview.recentComparison(closed, System.currentTimeMillis())?.let { comparison ->
                val latest = comparison.latest
                val side =
                    stringResource(
                        if (latest.side == Side.LONG) R.string.futures_long else R.string.futures_short,
                    )
                Text(
                    stringResource(
                        R.string.field_compare,
                        latest.symbol,
                        side,
                        latest.setup.orEmpty().trim(),
                        comparison.recent.trades,
                        fmtR(comparison.recent.avgR),
                        fmtR(comparison.previous.avgR),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelSecondary,
                )
            }
            val stats = Stats.summary(closed)
            Text(
                stringResource(R.string.review_numbers, fmtR(stats.avgR), signedCents(stats.pnl), fmtR(-stats.maxDrawdownR)),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelPrimary,
            )
            TradeMath.latest(closed, System.currentTimeMillis())?.let { (anchor, report) ->
                TradeMathSummary(anchor, report)
            }
            TradeReview.pnlWithoutBestWin(closed)?.let { rest ->
                Text(
                    stringResource(R.string.review_without_best, signedCents(rest)),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stats.pnl > 0 && rest <= 0) Cp.colors.warn else Cp.colors.labelSecondary,
                )
            }
        }
    }
}

@Composable
private fun TradeMathSummary(
    anchor: Position,
    report: TradeMath,
) {
    fun number(value: Double?) = value?.let { String.format(Locale.getDefault(), "%.2f", it) } ?: "—"
    val side = stringResource(if (anchor.side == Side.LONG) R.string.futures_long else R.string.futures_short)
    Text(
        stringResource(R.string.math_sample, anchor.symbol, side, anchor.setup.orEmpty(), report.trades),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.labelPrimary,
    )
    Text(
        stringResource(
            R.string.math_metrics,
            number(100 * report.bayesWinRate),
            number(report.expectedShortfall95R),
            number(report.sortino),
            number(report.profitFactor),
            number(report.quarterKelly?.times(100)),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
    if (report.observed > 0) {
        Text(
            stringResource(R.string.math_path, report.observed, number(report.meanMaeR), number(report.meanMfeR)),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
    }
    if (report.trades < Stats.MIN_TRADES) {
        Text(stringResource(R.string.review_small), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
    }
}

@Composable
internal fun ProgressChart(
    kind: Kind,
    positions: List<Position>,
    mode: CurveMode,
) {
    val points = equityCurve(positions, mode)
    if (!showsProgress(points)) return
    val summary =
        stringResource(
            R.string.futures_lessons_chart_kind,
            stringResource(tradeKindLabel(kind)),
            progressChartSummary(
                points,
                ProgressChartLabels(
                    empty = stringResource(R.string.futures_lessons_chart_empty),
                    summary = stringResource(R.string.futures_lessons_chart_summary),
                    trendUp = stringResource(R.string.cockpit_trend_up),
                    trendDown = stringResource(R.string.cockpit_trend_down),
                    trendFlat = stringResource(R.string.cockpit_trend_flat),
                ),
            ),
        )
    val (rawMin, rawMax) = curveMinMax(points)
    val lo = minOf(rawMin, 0.0)
    val hi = maxOf(rawMax, 0.0)
    val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Row {
            ChartAxisLabels(lo, hi, span, mode)
            EquityCanvas(points, lo, span, summary, Modifier.weight(1f))
        }
        ChartDateRow(positions)
        Text(
            axisValue(points.last(), mode),
            Modifier.align(Alignment.End),
            style = MaterialTheme.typography.labelLarge,
            color = if (points.last() >= 0.0) Cp.colors.success else Cp.colors.error,
        )
    }
}

@Composable
private fun ChartAxisLabels(
    lo: Double,
    hi: Double,
    span: Double,
    mode: CurveMode,
) {
    val c = Cp.colors
    BoxWithConstraints(
        Modifier
            .width(56.dp)
            .height(140.dp),
    ) {
        Text(
            axisValue(hi, mode),
            Modifier.align(Alignment.TopStart),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
        )
        Text(
            axisValue(0.0, mode),
            Modifier
                .align(Alignment.TopStart)
                .offset(y = maxHeight * ((hi - 0.0) / span).toFloat()),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
        )
        Text(
            axisValue(lo, mode),
            Modifier.align(Alignment.BottomStart),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
            maxLines = 1,
        )
    }
}

@Composable
private fun EquityCanvas(
    points: List<Double>,
    lo: Double,
    span: Double,
    summary: String,
    modifier: Modifier,
) {
    val c = Cp.colors
    val lineColor = if (points.last() >= 0.0) c.success else c.error
    Canvas(
        modifier
            .height(140.dp)
            .semantics { contentDescription = summary },
    ) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(Space.sm.toPx(), Space.xs.toPx()))
        val zeroY = size.height - ((0.0 - lo) / span * size.height).toFloat()
        drawLine(
            c.labelTertiary,
            Offset(0f, zeroY),
            Offset(size.width, zeroY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dash,
        )
        val step = size.width / (points.size - 1).coerceAtLeast(1)
        points.zipWithNext().forEachIndexed { i, (a, b) ->
            drawLine(
                lineColor,
                Offset(i * step, (size.height - ((a - lo) / span * size.height)).toFloat()),
                Offset((i + 1) * step, (size.height - ((b - lo) / span * size.height)).toFloat()),
                strokeWidth = 2.dp.toPx(),
            )
        }
    }
}

@Composable
private fun ChartDateRow(positions: List<Position>) {
    val dates = positions.mapNotNull { it.closedAt }
    if (dates.isEmpty()) return
    val formatter = DateTimeFormatter.ofPattern("dd MMM", Locale.getDefault())

    fun dayText(at: Long): String = formatter.format(Instant.ofEpochMilli(at).atZone(TradingDay.ZONE))
    Row(Modifier.fillMaxWidth()) {
        Text(
            dayText(dates.first()),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = Cp.colors.labelTertiary,
        )
        Text(
            dayText(dates.last()),
            style = MaterialTheme.typography.labelSmall,
            color = Cp.colors.labelTertiary,
        )
    }
}

private fun axisValue(
    value: Double,
    mode: CurveMode,
): String = if (mode == CurveMode.USDT) signedCents(value) else fmtR(value)
