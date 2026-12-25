package dev.clavent.ui.futures

import dev.clavent.R
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.futures.TradingDay
import dev.clavent.futures.hasReviewableOutcome
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

internal fun tradeKindLabel(kind: Kind): Int =
    when (kind) {
        Kind.REAL -> R.string.futures_journal_filter_real
        Kind.PAPER -> R.string.futures_journal_filter_paper
        Kind.EXPERIMENT -> R.string.futures_journal_filter_experiment
        Kind.SHADOW -> R.string.review_shadow
    }

/** Start on live exposure first. A history total must never add a simulation to a live trade. */
internal fun journalStartKind(positions: List<Position>): Kind {
    val available = positions.filterNot { it.unfilled }
    val active = available.filter { it.closedAt == null }
    return Kind.entries.firstOrNull { kind -> active.any { it.kind == kind } }
        ?: Kind.entries.firstOrNull { kind -> available.any { it.kind == kind } }
        ?: Kind.PAPER
}

private const val PRICE_SCALE = 6
private const val MINUTE_MS = 60_000L
private const val DAY_MS = 24 * 60 * 60_000L
private const val LAST_30_DAYS_MS = 30L * DAY_MS

/** Journal filter: one trade kind (null = all) and, for closed trades, an optional last-30-days window. */
internal data class JournalFilter(
    val kind: Kind? = null,
    val last30Days: Boolean = false,
)

/**
 * Journal rows after filtering. The period window bounds closed trades by their close time; positions
 * that are still open always stay, whatever their age. Unfilled waiting entries never show as trades.
 */
internal fun filteredJournal(
    positions: List<Position>,
    filter: JournalFilter,
    now: Long,
): List<Position> {
    val from = now - LAST_30_DAYS_MS
    return positions.filter { p ->
        !p.unfilled && (filter.kind == null || p.kind == filter.kind) &&
            (!filter.last30Days || p.closedAt?.let { it >= from } ?: true)
    }
}

/** Summary strip over the known closed trades of the filtered journal. */
internal data class JournalSummary(
    val trades: Int,
    val winRate: Double,
    val avgR: Double,
    val totalPnl: Double,
)

internal fun journalSummary(positions: List<Position>): JournalSummary {
    val known = knownClosed(positions)
    if (known.isEmpty()) return JournalSummary(0, 0.0, 0.0, 0.0)
    return JournalSummary(
        trades = known.size,
        winRate = known.count { (it.r ?: 0.0) > 0.0 }.toDouble() / known.size,
        avgR = known.map { it.r ?: 0.0 }.average(),
        totalPnl = known.sumOf { it.pnl ?: 0.0 },
    )
}

internal enum class DayLabel { TODAY, YESTERDAY, DATE }

internal data class ClosedDayGroup(
    val day: LocalDate,
    val label: DayLabel,
    val positions: List<Position>,
)

/** Closed trades grouped by Istanbul day, newest day first and newest close first inside a day. */
internal fun groupClosedByDay(
    positions: List<Position>,
    now: Long,
): List<ClosedDayGroup> {
    val today = TradingDay.dayOf(now)
    val byDay =
        positions
            .filter { it.closedAt != null && !it.unfilled }
            .sortedWith(
                compareByDescending<Position> { it.closedAt }
                    .thenByDescending { it.openedAt }
                    .thenBy { it.id },
            ).groupBy { TradingDay.dayOf(it.closedAt ?: now) }
    return byDay.entries
        .sortedByDescending { it.key }
        .map { (day, trades) ->
            val label =
                when (day) {
                    today -> DayLabel.TODAY
                    today.minusDays(1) -> DayLabel.YESTERDAY
                    else -> DayLabel.DATE
                }
            ClosedDayGroup(day, label, trades)
        }
}

/** A price rounded to six decimals with float artefacts gone (`110.05500000000001` shows as `110.055`). */
internal fun fmtPrice(value: Double): String =
    BigDecimal.valueOf(value)
        .setScale(PRICE_SCALE, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()

/** An R multiple like the USDT amounts: two decimals, a sign, and the R suffix. */
internal fun fmtR(
    value: Double,
    locale: Locale = Locale.getDefault(),
): String = signedCents(value, locale) + "R"

/** Planned reward/risk of a trade from its levels; null when the stop carries no risk distance. */
internal fun plannedRr(p: Position): Double? {
    val risk = abs(p.entry - p.stop)
    return if (risk <= 0.0) null else abs(p.tp - p.entry) / risk
}

/** Unrealized result in R (over the initial risk); null when the stop carries no risk distance. */
internal fun unrealizedR(
    p: Position,
    pnl: Double,
): Double? {
    val risk = p.qty * abs(p.entry - p.stop)
    return if (risk <= 0.0) null else pnl / risk
}

/** Whole minutes a position has been open, never negative. */
internal fun openMinutes(
    openedAt: Long,
    now: Long,
): Long = ((now - openedAt) / MINUTE_MS).coerceAtLeast(0)

/** A stored setup code as a human phrase: `trend_pullback` reads `Trend pullback`. */
internal fun humanSetup(setup: String?): String {
    val words = setup.orEmpty().replace(Regex("""[_-]+"""), " ").replace(Regex("""\s+"""), " ").trim()
    return words.replaceFirstChar { it.uppercase() }
}

/** Closed trades with a known result, in close order: the population every curve and count below uses. */
internal fun knownClosed(positions: List<Position>): List<Position> =
    positions
        .filter {
            it.hasReviewableOutcome()
        }.sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id })

internal const val PERCENT = 100.0
