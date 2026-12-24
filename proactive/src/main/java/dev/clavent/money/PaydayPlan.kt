package dev.clavent.money

import dev.clavent.budget.Due
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlin.math.roundToLong

/** Where the money sits at the end of a day. */
data class PlanDay(
    val day: LocalDate,
    val account: Long,
    val fund: Long,
)

/** "Spend this much and that much stays": the pay from today to the next payday. */
data class PaydayPlan(
    val start: LocalDate,
    val next: LocalDate,
    val spend: Long,
    val dues: List<Due>,
    /** What is left on the next payday, the fund's gain included; negative: it does not fit. */
    val saving: Long,
    val gain: Long,
    val moves: List<PlanMove>,
    val days: List<PlanDay>,
) {
    val perDay: Long get() = spend / ChronoUnit.DAYS.between(start, next).coerceAtLeast(1)

    fun saved() = SavedPlan(start, next, spend, saving.coerceAtLeast(0), moves)

    companion object {
        /**
         * [total]: account and fund together, [inFund] of it already in the fund. One part of the week's money and the
         * bills due in it come out of the fund on the first open day of the week; everything else keeps earning.
         */
        fun of(
            total: Long,
            inFund: Long,
            kept: Long,
            start: LocalDate,
            next: LocalDate,
            spend: Long,
            dues: List<Due>,
            daily: Double?,
            facts: Facts,
        ): PaydayPlan {
            val length = ChronoUnit.DAYS.between(start, next).toInt().coerceAtLeast(1)
            val bank = BankDays(facts.holidays)
            val out = redemptions(start, next, facts.step.coerceIn(1, MAX_STEP), bank)
            val edges = listOf(start) + out + next

            fun need(i: Int): Long {
                val days = ChronoUnit.DAYS.between(edges[i], edges[i + 1])
                // The day a bill is due may be the day money comes out; that money has to be there in the morning.
                return spend * days / length + dues.filter { it.day >= edges[i] && it.day < edges[i + 1] }.sumOf { it.amount }
            }
            val first = need(0)
            val moves = mutableListOf<PlanMove>()
            val account = total - inFund
            val opening = (account - first).let { if (daily == null && inFund == 0L) 0 else it }
            // A closed day cannot buy; the money goes in on the next open one.
            val buy = bank.after(start)
            if (opening >= MIN_MOVE && buy < next) moves += PlanMove(buy, round(opening))
            var fund = inFund + (moves.firstOrNull()?.amount ?: 0)
            if (inFund > 0 && opening <= -MIN_MOVE) {
                val back = minOf(fund, roundUp(-opening))
                moves += PlanMove(bank.after(start), -back, labels(dues, edges[0], edges[1]))
                fund -= back
            }
            if (fund > 0) {
                for (i in 1..out.size) {
                    val take = minOf(fund, roundUp(need(i)))
                    if (take < MIN_MOVE) continue
                    moves += PlanMove(out[i - 1], -take, labels(dues, edges[i], edges[i + 1]))
                    fund -= take
                }
            }
            val days = follow(total, inFund, start, length, spend, dues, moves)
            val rate = daily ?: 0.0
            var gain = 0.0
            for (d in days) gain = (gain + d.fund) * (1 + rate) - d.fund
            val won = gain.roundToLong()
            return PaydayPlan(start, next, spend, dues, total - kept - dues.sumOf { it.amount } - spend + won, won, moves, days)
        }

        private fun labels(
            dues: List<Due>,
            from: LocalDate,
            until: LocalDate,
        ) = dues.filter { it.day >= from && it.day < until }.map { it.label }

        /** Mondays (every [step] days), moved back when the bank is closed. */
        private fun redemptions(
            start: LocalDate,
            next: LocalDate,
            step: Int,
            bank: BankDays,
        ): List<LocalDate> {
            val monday = generateSequence(start.plusDays(1)) { it.plusDays(1) }.first { it.dayOfWeek == DayOfWeek.MONDAY }
            val first = if (step == WEEK || step == 2 * WEEK) monday else start.plusDays(step.toLong())
            return generateSequence(first) { it.plusDays(step.toLong()) }.takeWhile { it < next }
                .map(bank::before).filter { it > start }.distinct().toList()
        }

        private fun follow(
            total: Long,
            inFund: Long,
            start: LocalDate,
            length: Int,
            spend: Long,
            dues: List<Due>,
            moves: List<PlanMove>,
        ): List<PlanDay> {
            var fund = inFund
            var account = total - inFund
            return (0 until length).map { i ->
                val day = start.plusDays(i.toLong())
                val moved = moves.filter { it.day == day }.sumOf { it.amount }
                fund += moved
                account -= moved + spend * (i + 1) / length - spend * i / length + dues.filter { it.day == day }.sumOf { it.amount }
                PlanDay(day, account, fund)
            }
        }

        // Whole tens of lira: nobody redeems 3.357,14.
        private fun round(v: Long) = v / TEN * TEN

        private fun roundUp(v: Long) = (v + TEN - 1) / TEN * TEN

        private const val TEN = 1_000L
        private const val MIN_MOVE = 10_000L
        private const val WEEK = 7
        private const val MAX_STEP = 31
    }
}

/** When what the fund earns pays for the days on its own. */
data class Freedom(
    /** Days of a month the fund's gain pays for now. */
    val days: Double,
    /** What the fund would have to hold. */
    val needed: Long,
    /** Months until then with [saving] a month; null when it is never reached. */
    val months: Int?,
    /** The same, keeping its worth while prices rise; null: no price rise is known. [Long.MAX_VALUE]: the yield does not beat it. */
    val neededReal: Long? = null,
) {
    companion object {
        const val NEVER = Long.MAX_VALUE
        private const val MONTH = 30
        private const val YEAR = 365.0
        private const val CAP = 600

        fun of(
            fund: Long,
            daySpend: Long,
            daily: Double?,
            saving: Long,
            inflation: Double?,
        ): Freedom? {
            if (daily == null || daily <= 0 || daySpend <= 0) return null
            val month = (1 + daily).pow(MONTH) - 1
            val needed = (daySpend * MONTH / month).roundToLong()
            var value = fund.toDouble()
            var months = 0
            while (value < needed && months < CAP) {
                val next = value * (1 + month) + saving
                if (next <= value) break
                value = next
                months++
            }
            val real =
                inflation?.let {
                    val rise = (1 + it / 100).pow(MONTH / YEAR) - 1
                    val left = (1 + month) / (1 + rise) - 1
                    if (left <= 0.0) NEVER else (daySpend * MONTH / left).roundToLong()
                }
            return Freedom(fund * month / daySpend, needed, months.takeIf { value >= needed }, real)
        }
    }
}
