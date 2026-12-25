package dev.clavent.money

import dev.clavent.budget.Kind
import dev.clavent.budget.Paydays
import dev.clavent.budget.Recurring
import dev.clavent.budget.RecurringCatchUp
import dev.clavent.signal.DaySeries
import dev.clavent.signal.Days
import dev.clavent.signal.Stats
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.random.Random

enum class Way { CASH, INSTALMENTS, WAIT }

/** The end of one stretch before a pay, in kuruş. */
data class MonthPoint(
    val day: LocalDate,
    val low: Long,
    val mid: Long,
    val high: Long,
)

data class WayView(
    val way: Way,
    val total: Long,
    val perMonth: Long,
    /** WAIT: the first day it fits; null: not within a year. */
    val on: LocalDate?,
    val points: List<MonthPoint>,
    /** 0..100: the runs that go under zero on some day. */
    val risk: Int,
)

data class Decision(
    val price: Long,
    val ways: List<WayView>,
) {
    /** Waiting costs time, instalments cost money, cash costs safety: the cheapest way that stays safe. */
    val best: WayView? get() = ways.filter { it.risk <= SAFE && (it.way != Way.WAIT || it.on != null) }.minWithOrNull(compareBy({ it.total }, { it.way.ordinal }))

    companion object {
        const val SAFE = 10
    }
}

/** Everything a month of this user costs and brings. */
data class LifeMonth(
    val balance: Long,
    val habit: DaySeries,
    val salary: Long,
    val payday: Int,
    val nextPay: LocalDate,
    val recurring: List<Recurring>,
    /** The usual card bill and its day; null when there is none. */
    val card: Pair<Int, Long>?,
    val saving: Long,
    /** The days the bank works, for a payday counted from the month's end. */
    val open: (LocalDate) -> Boolean = Paydays.WEEKDAYS,
)

/** One big purchase three ways, a year ahead at most (ADR-0101). */
object Decisions {
    private const val RUNS = 400
    private const val MONTHS = 6
    private const val YEAR = 12
    private const val KURUS = 100
    private const val LOW = 0.1
    private const val HIGH = 0.9

    fun of(
        price: Long,
        instalments: Int,
        instalmentTotal: Long,
        life: LifeMonth,
        today: LocalDate,
    ): Decision? {
        val past = life.habit.before(today)
        if (past.size < Outlooks.MIN_DAYS || price <= 0) return null
        val base = run(life, today, YEAR) { 0 }
        // The first pay after which the price can leave and the money still holds until the next pay.
        val wait = (0 until YEAR - 1).firstOrNull { i -> base.points[i + 1].low >= price }?.let { base.pays[it] }
        val each = instalmentTotal / instalments.coerceAtLeast(1)
        val cash = run(life, today, MONTHS) { day -> if (day == today.plusDays(1)) price else 0 }
        val part =
            run(life, today, MONTHS) { day ->
                val i = ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(day)).toInt()
                if (day == RecurringCatchUp.dateIn(YearMonth.from(day), today.dayOfMonth) && i in 1..instalments) each else 0
            }
        val later = run(life, today, MONTHS) { day -> if (day == wait) price else 0 }
        return Decision(
            price,
            listOf(
                WayView(Way.CASH, price, price, today, cash.points, cash.risk),
                WayView(Way.INSTALMENTS, instalmentTotal, each, today, part.points, part.risk),
                WayView(Way.WAIT, price, price, wait, later.points, later.risk),
            ),
        )
    }

    private class Run(
        val points: List<MonthPoint>,
        val pays: List<LocalDate>,
        val risk: Int,
    )

    private fun run(
        life: LifeMonth,
        today: LocalDate,
        months: Int,
        extra: (LocalDate) -> Long,
    ): Run {
        val (weekend, workday) = life.habit.before(today).partition { Days.weekend(it.first) }
        val pools = mapOf(true to weekend, false to workday).mapValues { (_, l) -> l.ifEmpty { weekend + workday }.map { (it.second * KURUS).toLong() } }
        val pays =
            generateSequence(life.nextPay) { Paydays.dateOf(YearMonth.from(it).plusMonths(1), life.payday, life.open) }.take(months + 1).toList()
        val days = generateSequence(today.plusDays(1)) { it.plusDays(1) }.takeWhile { it < pays.last() }.toList()
        val fixed =
            days.map { day ->
                val ym = YearMonth.from(day)
                val bills =
                    life.recurring.filter { r ->
                        r.active && r.kind == Kind.FIXED && RecurringCatchUp.dateIn(ym, r.day) == day && !r.start.isAfter(ym) &&
                            (r.end == null || !r.end!!.isBefore(ym)) && (r.lastPosted == null || r.lastPosted!!.isBefore(ym))
                    }.sumOf { it.amount }
                val card = life.card?.takeIf { RecurringCatchUp.dateIn(ym, it.first) == day }?.second ?: 0
                val pay = if (day in pays) life.salary - life.saving else 0
                pay - bills - card - extra(day)
            }
        val ends = pays.map { it.minusDays(1) }.drop(1)
        val at = days.withIndex().filter { it.value in ends || it.value == pays[0].minusDays(1) }.map { it.index }
        val seen = List(at.size) { ArrayList<Long>(RUNS) }
        val random = Random(Stats.SEED)
        var broke = 0
        repeat(RUNS) {
            var balance = life.balance
            var under = false
            var point = 0
            days.forEachIndexed { i, day ->
                balance += fixed[i] - pools.getValue(Days.weekend(day)).random(random)
                if (balance < 0) under = true
                if (point < at.size && at[point] == i) seen[point++].add(balance)
            }
            if (under) broke++
        }
        val points =
            at.mapIndexed { i, index ->
                val v = seen[i].map { it.toDouble() }
                MonthPoint(days[index], Stats.quantile(v, LOW).toLong(), Stats.median(v).toLong(), Stats.quantile(v, HIGH).toLong())
            }
        // Pay may be tomorrow: then no day is left before it and the balance itself is the first point.
        val all = if (points.size == pays.size) points else listOf(MonthPoint(today, life.balance, life.balance, life.balance)) + points
        return Run(all, pays, Math.round(broke * 100f / RUNS))
    }
}
