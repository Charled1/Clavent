package dev.clavent.signal

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.sqrt

/** Two series of the user's own that may go together; the direction is fixed before anything is looked at. */
data class Pairing(
    val cause: String,
    val effect: String,
    val lagDays: Int,
) {
    val key: String get() = "$cause>$effect"
}

/** Seen once and told to nobody: only days after [since] can confirm it. */
data class Suspicion(
    val up: Boolean,
    val since: LocalDate,
)

/** Stood both tests. */
data class Settled(
    val up: Boolean,
    val since: LocalDate,
    val told: LocalDate,
)

/** What the weekly looks remember; it holds no value of the user's. */
data class TwiceMemory(
    val looked: LocalDate? = null,
    val waiting: Map<String, Suspicion> = emptyMap(),
    val settled: Map<String, Settled> = emptyMap(),
    /** "Bunu gösterme": never told again. */
    val hidden: Set<String> = emptySet(),
)

/** A level that moved, over the days it is said about. */
data class Move(
    val key: String,
    val before: Double,
    val after: Double,
    val days: Int,
)

/** The days one pair stands on: the effect after a low and after a high cause. */
data class PairDays(
    val pairing: Pairing,
    val days: List<LocalDate>,
    val rho: Double,
    /** The cause's middle: what splits the days in two. */
    val middle: Double,
    val low: List<Double>,
    val high: List<Double>,
) {
    val gap: Double get() = Stats.median(high) - Stats.median(low)
}

/**
 * ADR-0113: what the health area says by itself. A first sight is only written down; it is told when days that came after it
 * say the same. [TwiceTest] counts the false sentences on days that have nothing to do with each other.
 */
object Twice {
    const val WINDOW = 84L
    const val MIN_DAYS = 28
    private const val EVERY = 7L

    private const val MIN_RHO = 0.35
    private const val FALSE_RATE = 0.1
    private const val AGAIN_DAYS = 21
    private const val AGAIN_RHO = 0.3
    private const val AGAIN_P = 0.05
    private const val GIVE_UP = 70L

    /** Under this a told pair is no longer shown: it has dissolved. */
    private const val FADED_RHO = 0.2

    private const val RECENT = 14L
    private const val BEFORE = 42L
    private const val MIN_BEFORE = 14
    private const val MIN_RECENT = 5
    private const val FIRST_Z = 2.576
    private const val AGAIN_Z = 2.3

    /** Next to the usual ups and downs of single days a smaller change is not worth a word. */
    private const val MIN_SPREADS = 0.75
    private const val MOVE_REST = 56L
    private const val MEMORY = 5

    val PAIRS =
        listOf(
            Pairing("sleep", "blood_pressure", 0),
            Pairing("sleep", "pulse", 0),
            Pairing("steps", "sleep", 1),
            Pairing("steps", "blood_pressure", 1),
            Pairing("stress", "sleep", 1),
            Pairing("stress", "blood_pressure", 1),
            Pairing("water", "blood_pressure", 1),
            Pairing("sleep", "stress", 0),
        )

    /** The smallest change that means something: in the unit itself, or as a share of the old level. */
    private class Least(
        val value: Double = 0.0,
        val share: Double = 0.0,
    )

    private val MOVES =
        mapOf(
            "blood_pressure" to Least(5.0),
            "pulse" to Least(5.0),
            "sleep" to Least(30.0),
            "steps" to Least(share = 0.2),
            "spo2" to Least(2.0),
        )

    /** One look a week; on any other day the memory comes back as it was. */
    fun look(
        series: Map<String, DaySeries>,
        today: LocalDate,
        memory: TwiceMemory,
    ): TwiceMemory {
        if (memory.looked != null && ChronoUnit.DAYS.between(memory.looked, today) in 0 until EVERY) return memory
        return moves(series, today, links(series, today, memory)).copy(looked = today)
    }

    private fun links(
        series: Map<String, DaySeries>,
        today: LocalDate,
        memory: TwiceMemory,
    ): TwiceMemory {
        val seen = PAIRS.map { p -> pairs(series, p, today.minusDays(WINDOW), today)?.takeIf { it.n >= MIN_DAYS && abs(it.rho) >= MIN_RHO } }
        // The whole list is one family: eight tries are more chances to be fooled than one.
        val first = Stats.discoveries(seen.map { it?.p() ?: 1.0 }, FALSE_RATE).toSet()
        var out = memory
        PAIRS.forEachIndexed { i, p ->
            if (p.key in memory.settled || p.key in memory.hidden) return@forEachIndexed
            val waiting = memory.waiting[p.key]
            if (waiting == null) {
                val rho = seen[i]?.rho ?: 0.0
                if (i in first) out = out.copy(waiting = out.waiting + (p.key to Suspicion(rho > 0, today)))
                return@forEachIndexed
            }
            val fresh = pairs(series, p, waiting.since, today)
            val again = fresh != null && fresh.n >= AGAIN_DAYS && fresh.rho * side(waiting.up) >= AGAIN_RHO && fresh.p() <= AGAIN_P
            if (again) out = out.copy(settled = out.settled + (p.key to Settled(waiting.up, waiting.since, today)))
            if (again || waiting.since.plusDays(GIVE_UP) <= today) out = out.copy(waiting = out.waiting - p.key)
        }
        return out
    }

    private fun side(up: Boolean) = if (up) 1 else -1

    private class Pairs(
        val days: List<LocalDate>,
        val cause: List<Double>,
        val effect: List<Double>,
        lag: Long,
    ) {
        val n = days.size
        private val x = Signals.level(days.zip(cause))
        private val y = Signals.level(days.map { it.plusDays(lag) }.zip(effect))
        val rho: Double = if (n < 2) 0.0 else Stats.rankCorrelation(x, y)

        fun p() = Stats.linkP(x, y)
    }

    /** Both ends of a pair lie in [from] until [to]. */
    private fun pairs(
        series: Map<String, DaySeries>,
        p: Pairing,
        from: LocalDate,
        to: LocalDate,
    ): Pairs? {
        val cause = series[p.cause] ?: return null
        val effect = series[p.effect] ?: return null
        val rows =
            cause.before(to).filter { it.first >= from }.mapNotNull { (d, v) ->
                val then = d.plusDays(p.lagDays.toLong())
                effect.values[then]?.takeIf { then < to }?.let { Triple(d, v, it) }
            }
        return Pairs(rows.map { it.first }, rows.map { it.second }, rows.map { it.third }, p.lagDays.toLong())
    }

    /** How many days of the last twelve weeks have both; what is missing for a first look. */
    fun counted(
        series: Map<String, DaySeries>,
        p: Pairing,
        today: LocalDate,
    ): Int = pairs(series, p, today.minusDays(WINDOW), today)?.n ?: 0

    /** The days a settled pair is told with; null while they are too few or no longer say it. */
    fun shown(
        series: Map<String, DaySeries>,
        p: Pairing,
        today: LocalDate,
        memory: TwiceMemory,
    ): PairDays? {
        val told = memory.settled[p.key]?.takeIf { p.key !in memory.hidden } ?: return null
        val now = pairs(series, p, today.minusDays(WINDOW), today)?.takeIf { it.n >= MIN_DAYS && it.rho * side(told.up) >= FADED_RHO } ?: return null
        val middle = Stats.median(now.cause)
        val (high, low) = now.cause.zip(now.effect).partition { it.first > middle }
        if (high.isEmpty() || low.isEmpty()) return null
        val out = PairDays(p, now.days, now.rho, middle, low.map { it.second }, high.map { it.second })
        // The two groups have to differ the way the pair says, or the sentence would contradict its own picture.
        return out.takeIf { it.gap * side(told.up) > 0 }
    }

    // -- a level that moved ------------------------------------------------------------------------------------------

    private fun moveKey(key: String) = "move:$key"

    private fun moves(
        series: Map<String, DaySeries>,
        today: LocalDate,
        memory: TwiceMemory,
    ): TwiceMemory {
        var out = memory
        for (name in MOVES.keys) {
            val s = series[name] ?: continue
            val key = moveKey(name)
            if (key in memory.hidden) continue
            // Said once is enough while it is news.
            if (memory.settled[key]?.let { it.told.plusDays(MOVE_REST) > today } == true) continue
            val waiting = memory.waiting[key]
            if (waiting == null) {
                step(s, today.minusDays(RECENT), today, FIRST_Z)?.let { out = out.copy(waiting = out.waiting + (key to Suspicion(it.after > it.before, today))) }
            } else if (waiting.since.plusDays(RECENT) <= today) {
                // The old level stays the one from before the first sight; only the new days are new.
                val again = confirmed(s, waiting)
                out = out.copy(waiting = out.waiting - key, settled = if (again == null) out.settled - key else out.settled + (key to Settled(waiting.up, waiting.since, today)))
            }
        }
        return out
    }

    private fun confirmed(
        s: DaySeries,
        w: Suspicion,
    ): Move? = step(s, w.since, w.since.plusDays(RECENT), AGAIN_Z, w.since.minusDays(RECENT))?.takeIf { (it.after > it.before) == w.up }

    /** A told move while it is fresh news. */
    fun moved(
        series: Map<String, DaySeries>,
        today: LocalDate,
        memory: TwiceMemory,
    ): List<Move> =
        MOVES.keys.mapNotNull { name ->
            val told = memory.settled[moveKey(name)]?.takeIf { moveKey(name) !in memory.hidden && it.told.plusDays(MOVE_REST) > today }
            val s = series[name]
            if (told == null || s == null) null else confirmed(s, Suspicion(told.up, told.since))
        }

    /** The days in [from] until [to] against the six weeks before [until]; null when the difference is not worth a word. */
    private fun step(
        s: DaySeries,
        from: LocalDate,
        to: LocalDate,
        least: Double,
        until: LocalDate = from,
    ): Move? {
        val rows = s.before(to).filter { it.first >= until.minusDays(BEFORE) && (it.first < until || it.first >= from) }
        val level = Signals.level(rows)
        val before = rows.indices.filter { rows[it].first < until }
        val after = rows.indices.filter { rows[it].first >= from }
        if (before.size < MIN_BEFORE || after.size < MIN_RECENT) return null
        val old = before.map { rows[it].second }.average()
        val base = before.map { level[it] }
        val gap = after.map { level[it] }.average() - base.average()
        val needed = MOVES.getValue(s.key).let { maxOf(it.value, it.share * abs(old)) }
        val spread = sqrt(base.sumOf { (it - base.average()) * (it - base.average()) } / (base.size - 1))
        if (abs(gap) < needed || abs(gap) < MIN_SPREADS * spread) return null
        // Neighbouring days resemble each other, so they hold fewer independent days than they have.
        val memory = 1 + 2 * (1..MEMORY).sumOf { lag -> (1 - lag.toDouble() / base.size) * Stats.memoryOf(base, lag).coerceAtLeast(0.0) }
        val error = spread * sqrt(memory / after.size + memory / base.size)
        if (abs(gap) < least * error) return null
        return Move(s.key, old, old + gap, after.size)
    }
}
