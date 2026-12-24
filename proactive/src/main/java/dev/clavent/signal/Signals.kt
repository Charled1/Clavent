package dev.clavent.signal

import java.time.LocalDate
import kotlin.math.abs

/** One day against the user's own normal. [position] puts every series on one ruler: ±[Deviations.EDGE] is the edge of the range. */
data class Deviation(
    val key: String,
    val value: Double,
    val median: Double,
    val low: Double,
    val high: Double,
    val position: Double,
    val outside: Boolean,
    val n: Int,
)

/** The range eight of ten days fall in, from [days] recorded days of the user's own. */
data class Usual(
    val median: Double,
    val low: Double,
    val high: Double,
    val days: Int,
)

/** "Bugün, sana göre": the range eight of ten days fall in, from the user's own last weeks. */
object Deviations {
    /** Where the range ends on the common ruler (the 90th percentile of a bell curve). */
    const val EDGE = 1.28
    const val LIMIT = 3.0
    const val MIN_DAYS = 10

    /** How many days back the range looks. */
    const val WINDOW = 56L
    private const val LOW = 0.1
    private const val HIGH = 0.9

    /** A series that never moves gets this share of its median as its range, so a tiny change is not news. */
    private const val MIN_SPREAD = 0.05
    private const val TINY = 1e-6

    /** The range before [day]; null with fewer than [MIN_DAYS] recorded days there. [minSpread] 0: only what was recorded. */
    fun usual(
        s: DaySeries,
        day: LocalDate,
        minSpread: Double = MIN_SPREAD,
    ): Usual? {
        val past = s.before(day).filter { it.first >= day.minusDays(WINDOW) }.map { it.second }
        if (past.size < MIN_DAYS) return null
        val median = Stats.median(past)
        val floor = maxOf(abs(median) * minSpread, TINY)
        val low = minOf(Stats.quantile(past, LOW), median - floor)
        val high = maxOf(Stats.quantile(past, HIGH), median + floor)
        return Usual(median, low, high, past.size)
    }

    /**
     * [closed]: [day] is over, so a total that stayed low is low.
     * Null: no value that day or too few days before it.
     */
    fun of(
        s: DaySeries,
        day: LocalDate,
        closed: Boolean = false,
    ): Deviation? {
        val value = s.values[day]
        val usual = usual(s, day)
        if (value == null || usual == null) return null
        val (median, low, high) = usual
        val side = if (value >= median) high - median else median - low
        val position = ((value - median) / side * EDGE).coerceIn(-LIMIT, LIMIT)
        val outside = value > high || (value < low && (closed || !s.adds))
        return Deviation(s.key, value, median, low, high, position, outside, usual.days)
    }
}

enum class DayPart { ALL, WEEKEND, WORKDAY }

/** A level that moved and stayed: the daily mean [before] and [after], the chance [p] of seeing it by luck, the recent [days]. */
data class Shift(
    val key: String,
    val part: DayPart,
    val before: Double,
    val after: Double,
    val p: Double,
    val n: Int,
    val days: List<LocalDate>,
)

/** What [effect] was [lagDays] after days with a low and with a high [cause]. */
data class Link(
    val cause: String,
    val effect: String,
    val lagDays: Int,
    val rho: Double,
    val p: Double,
    val n: Int,
    val low: List<Double>,
    val high: List<Double>,
) {
    val lowMedian: Double get() = Stats.median(low)
    val highMedian: Double get() = Stats.median(high)
}

object Signals {
    /** At most one in ten of the reported findings may be chance. */
    const val FALSE_RATE = 0.1
    private const val HISTORY = 56L
    private const val RECENT = 14L
    private const val MIN_BEFORE = 6
    private const val MIN_RECENT = 4

    /** A change smaller than this share of the old level is not worth a word even when it is certain. */
    private const val MIN_CHANGE = 0.2
    private const val MIN_LINK_DAYS = 21
    private const val MIN_RHO = 0.4

    /** The last two weeks against the six before, for all days and for weekends and workdays apart; today is left out. */
    fun shifts(
        series: List<DaySeries>,
        today: LocalDate,
    ): List<Shift> {
        val tested =
            series.flatMap { s ->
                val days = s.before(today).filter { it.first >= today.minusDays(HISTORY) }
                DayPart.entries.mapNotNull { part -> test(s.key, part, days, today) }
            }
        val kept = Stats.discoveries(tested.map { it.p }, FALSE_RATE).map { tested[it] }
        return kept.groupBy { it.key }.values.map(::told)
            .filter { abs(it.after - it.before) >= abs(it.before) * MIN_CHANGE }
            .sortedBy { it.p }
    }

    /** One change is told once: by the part it lives in when only that part moved, otherwise for all days. */
    private fun told(found: List<Shift>): Shift {
        val parts = found.filter { it.part != DayPart.ALL }
        return parts.singleOrNull() ?: found.firstOrNull { it.part == DayPart.ALL } ?: parts.minBy { it.p }
    }

    private fun test(
        key: String,
        part: DayPart,
        days: List<Pair<LocalDate, Double>>,
        today: LocalDate,
    ): Shift? {
        val own = days.filter { part == DayPart.ALL || Days.weekend(it.first) == (part == DayPart.WEEKEND) }
        val (recent, before) = own.partition { it.first >= today.minusDays(RECENT) }
        if (before.size < MIN_BEFORE || recent.size < MIN_RECENT) return null
        return Shift(
            key,
            part,
            before.map { it.second }.average(),
            recent.map { it.second }.average(),
            Stats.shuffleP(before, recent),
            own.size,
            recent.map { it.first },
        )
    }

    /** Links between different series on the same day and the day after, weekly rhythm taken out, strongest first. */
    fun links(
        series: List<DaySeries>,
        today: LocalDate,
    ): List<Link> {
        val tested =
            series.flatMapIndexed { i, a ->
                series.flatMapIndexed { j, b ->
                    listOfNotNull(
                        if (i < j) link(a, b, 0, today) else null,
                        if (i != j) link(a, b, 1, today) else null,
                    )
                }
            }
        return Stats.discoveries(tested.map { it.p }, FALSE_RATE).map { tested[it] }
            .filter { abs(it.rho) >= MIN_RHO && it.high.isNotEmpty() && it.low.isNotEmpty() && steady(it) }
            .sortedByDescending { abs(it.rho) }
            .distinctBy { setOf(it.cause, it.effect) }
    }

    /** The two groups must differ the way the correlation says. */
    private fun steady(l: Link) = (l.highMedian - l.lowMedian) * l.rho > 0

    private fun link(
        cause: DaySeries,
        effect: DaySeries,
        lag: Int,
        today: LocalDate,
    ): Link? {
        val pairs =
            cause.before(today).filter { it.first >= today.minusDays(HISTORY) }.mapNotNull { (d, v) ->
                val then = d.plusDays(lag.toLong())
                effect.values[then]?.takeIf { then < today }?.let { Triple(d, v, it) }
            }
        if (pairs.size < MIN_LINK_DAYS) return null
        val x = level(pairs.map { it.first to it.second })
        val y = level(pairs.map { it.first.plusDays(lag.toLong()) to it.third })
        val middle = Stats.median(pairs.map { it.second })
        val (high, low) = pairs.partition { it.second > middle }
        return Link(
            cause.key,
            effect.key,
            lag,
            Stats.rankCorrelation(x, y),
            Stats.linkP(x, y),
            pairs.size,
            low.map { it.third },
            high.map { it.third },
        )
    }

    /** Each value against the median of its own kind of day, so "both go up at weekends" does not read as a link. */
    internal fun level(days: List<Pair<LocalDate, Double>>): List<Double> {
        val normal = days.groupBy { Days.weekend(it.first) }.mapValues { (_, l) -> Stats.median(l.map { it.second }) }
        return days.map { (d, v) -> v - normal.getValue(Days.weekend(d)) }
    }
}
