package dev.clavent.money

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlin.math.roundToLong

/** The fund as the money's second pocket: putting money in or taking it out never changes the balance, only its gain does. */
class FundLedger(
    private val fund: Fund,
    private val facts: Facts,
) {
    private val prices = fund.prices.filter { it.price > 0 }.sortedBy { it.day }

    /** What one lira gains a day after tax; null when neither prices nor a yearly yield are known. */
    val daily: Double? by lazy {
        val last = prices.lastOrNull()
        val first = last?.let { l -> prices.firstOrNull { it.day >= l.day.minusDays(RATE_DAYS) } }
        val span = if (first == null || last == null) 0 else ChronoUnit.DAYS.between(first.day, last.day)
        val gross =
            if (first != null && last != null && span >= MIN_SPAN) {
                (last.price / first.price).pow(1.0 / span) - 1
            } else {
                facts.yearly?.let { (1 + it.value / PERCENT).pow(1.0 / YEAR) - 1 }
            }
        gross?.let { it * keep() }
    }

    private fun keep() = 1 - facts.tax.value.coerceIn(0.0, PERCENT) / PERCENT

    /** Growth between two days: the fund's own prices where they reach, the yield elsewhere. */
    private fun growth(
        from: LocalDate,
        to: LocalDate,
    ): Double {
        if (to <= from) return 1.0
        val a = prices.lastOrNull { it.day <= from }
        val b = prices.lastOrNull { it.day <= to }
        val measured = if (a != null && b != null && b.day > a.day) 1 + (b.price / a.price - 1) * keep() else 1.0
        // Days no price has reached yet (a weekend, or a source that went quiet) follow the yield.
        val open = ChronoUnit.DAYS.between(maxOf(from, b?.takeIf { a != null }?.day ?: from), to)
        return measured * (1 + (daily ?: 0.0)).pow(open.toDouble())
    }

    fun value(on: LocalDate): Long {
        val moves = fund.moves.filter { it.day <= on }.sortedBy { it.day }
        var value = 0.0
        var day = moves.firstOrNull()?.day ?: return 0
        for (m in moves) {
            value = value * growth(day, m.day) + m.amount
            day = m.day
        }
        return (value * growth(day, on)).roundToLong().coerceAtLeast(0)
    }

    /** Taken from the account and not yet back. */
    fun paidIn(on: LocalDate): Long = fund.moves.filter { it.day <= on && !it.found }.sumOf { it.amount }

    /** What the balance does not know yet: the gain, and money that was already in the fund. */
    fun pocket(on: LocalDate): Long = value(on) - paidIn(on)

    fun gain(
        from: LocalDate,
        to: LocalDate,
    ): Long = value(to) - value(from.minusDays(1)) - fund.moves.filter { it.day in from..to }.sumOf { it.amount }

    /** The move that makes the fund hold [amount] on [on]: "fonda 31.240 var". */
    fun correction(
        amount: Long,
        on: LocalDate,
    ): FundMove = FundMove(on, amount - value(on), found = true)

    private companion object {
        const val RATE_DAYS = 35L
        const val MIN_SPAN = 5L
        const val YEAR = 365.0
        const val PERCENT = 100.0
    }
}
