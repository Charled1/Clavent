package dev.clavent.ui.futures

import dev.clavent.futures.GateScoreRow
import dev.clavent.futures.Kind
import dev.clavent.futures.Lesson
import dev.clavent.futures.Position
import dev.clavent.futures.Side

/** Live P/L of an open position: the stored exchange figure, else priced from [mark]; a waiting entry has none. */
internal fun openPnl(
    p: Position,
    mark: Double?,
): Double? =
    if (p.pendingUntil != null) {
        null
    } else {
        p.unrealizedPnl ?: mark?.let { price ->
            val sign = if (p.side == Side.LONG) 1.0 else -1.0
            (price - p.entry) * p.qty * sign
        }
    }

/** Cumulative result from zero, in USDT or in R, exactly as the equity chart plots it. */
internal fun equityCurve(
    positions: List<Position>,
    mode: CurveMode,
): List<Double> =
    knownClosed(positions).runningFold(0.0) { acc, p ->
        val step = if (mode == CurveMode.USDT) p.pnl ?: 0.0 else p.r ?: 0.0
        acc + step
    }

internal fun curveMinMax(points: List<Double>): Pair<Double, Double> {
    return if (points.isEmpty()) 0.0 to 0.0 else points.min() to points.max()
}

/** The kind the lessons screen opens on: the first of REAL, PAPER, EXPERIMENT that has closed trades. */
internal fun defaultLessonKind(positions: List<Position>): Kind {
    val counts = lessonKindCounts(positions)
    return listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT).firstOrNull { (counts[it] ?: 0) > 0 } ?: Kind.PAPER
}

/** Known closed trades per screened kind; SHADOW trades never enter the lessons scorecards. */
internal fun lessonKindCounts(positions: List<Position>): Map<Kind, Int> {
    val known = knownClosed(positions)
    return listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT).associateWith { kind -> known.count { it.kind == kind } }
}

/** Share of block verdicts judged right; null when the rule was never judged as a block. */
internal fun gateBlockShare(row: GateScoreRow): Double? {
    return if (row.blockTotal == 0) null else row.rightAsBlock.toDouble() / row.blockTotal
}

/** Distilled lessons with the lesson of [highlightTradeId] first (linked from the journal), then newest first. */
internal fun distilledOrder(
    lessons: List<Lesson>,
    highlightTradeId: String?,
): List<Lesson> =
    lessons.sortedWith(
        compareByDescending<Lesson> { highlightTradeId != null && it.tradeId == highlightTradeId }
            .thenByDescending { it.createdAt }
            .thenBy { it.id },
    )
