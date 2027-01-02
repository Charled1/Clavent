package dev.clavent.budget

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * The main balance (user decisions 2026-12-06): income adds, spending (fixed, variable) and money moved into investments
 * take away; a saving record stays inside (goals are part of the main balance). Credit card purchases are not recorded;
 * paying the card is an ordinary expense. It is never typed in (user, same day): what earlier months left over is
 * carried, and this month's income and spending move it.
 */
object MainMoney {
    /** One kind's total over the months before this one. */
    data class Total(val kind: Kind, val amount: Long)

    data class Dated(val kind: Kind, val amount: Long, val date: LocalDate)

    /** The balance in its parts: what earlier months carried over, this month's income and what went out. */
    data class Split(val carried: Long, val income: Long, val out: Long) {
        val balance: Long get() = carried + income - out
    }

    fun sign(kind: Kind): Int =
        when (kind) {
            Kind.INCOME -> 1
            Kind.FIXED, Kind.VARIABLE, Kind.INVEST -> -1
            Kind.SAVING, Kind.TRANSFER -> 0
        }

    fun split(
        carried: List<Total>,
        month: List<Dated>,
    ): Split =
        Split(
            carried = carried.sumOf { sign(it.kind) * it.amount },
            income = month.filter { sign(it.kind) > 0 }.sumOf { it.amount },
            out = month.filter { sign(it.kind) < 0 }.sumOf { it.amount },
        )

    /** Null when nothing is known yet: no record at all. */
    fun splitOrNull(
        carried: List<Total>,
        month: List<Dated>,
    ): Split? = if (carried.isEmpty() && month.isEmpty()) null else split(carried, month)

    /** What each month put aside: money moved into savings or investments was kept, not spent. */
    fun monthlyNets(entries: List<Dated>): Map<YearMonth, Long> =
        entries.groupBy { YearMonth.from(it.date) }.mapValues { (_, list) -> list.sumOf { if (it.kind == Kind.INVEST) 0 else sign(it.kind) * it.amount } }

    /** The average net of the three full months before [now]; months without records count as 0; never below 0. */
    fun pace(
        nets: Map<YearMonth, Long>,
        now: YearMonth,
    ): Long {
        val months = (1..PACE_MONTHS).map { now.minusMonths(it.toLong()) }
        if (months.none { it in nets }) return 0
        return (months.sumOf { nets[it] ?: 0 } / PACE_MONTHS).coerceAtLeast(0)
    }

    const val PACE_MONTHS = 3
}

/** A saving goal (house, car, computer…). [share] caps what it takes from the main balance; null = what is left. */
data class SavingGoal(
    val id: Long,
    val name: String,
    val icon: String,
    val target: Long,
    val due: LocalDate?,
    val priority: Int,
    val share: Long?,
    val assetId: Long?,
    val createdAt: Long,
)

data class GoalView(
    val goal: SavingGoal,
    val fromMain: Long,
    val fromInvest: Long,
) {
    val saved: Long get() = fromMain + fromInvest
    val left: Long get() = (goal.target - saved).coerceAtLeast(0)
}

data class GoalPlan(
    val view: GoalView,
    val percent: Int,
    /** With a date: what is still needed per month to make it; null without a date or when already full. */
    val monthlyNeeded: Long?,
    /** When it fills at the current saving pace (waiting for the goals before it); null without a pace. */
    val eta: YearMonth?,
)

object GoalMath {
    /** Goals in order with what each gets from the main balance and its investment; and what stays free. */
    fun allocate(
        main: Long,
        goals: List<SavingGoal>,
        investValue: (Long) -> Long?,
    ): Pair<List<GoalView>, Long> {
        var rest = main.coerceAtLeast(0)
        val sorted = goals.sortedWith(compareBy({ it.priority }, { it.createdAt }, { it.id }))
        // One investment under two goals is still one sum: the first takes what it needs, the next what is left.
        val held = sorted.mapNotNull { it.assetId }.distinct().associateWith { (investValue(it) ?: 0).coerceAtLeast(0) }.toMutableMap()
        val views =
            sorted.mapIndexed { i, g ->
                val value = g.assetId?.let { held[it] } ?: 0
                val invest = if (sorted.drop(i + 1).any { it.assetId != null && it.assetId == g.assetId }) minOf(value, g.target.coerceAtLeast(0)) else value
                g.assetId?.let { held[it] = value - invest }
                val need = (g.target - invest).coerceAtLeast(0)
                val take = minOf(rest, need, g.share ?: need)
                rest -= take
                GoalView(g, take, invest)
            }
        return views to rest
    }

    fun plan(
        views: List<GoalView>,
        pace: Long,
        now: YearMonth,
    ): List<GoalPlan> {
        var ahead = 0L
        return views.map { v ->
            ahead += v.left
            val percent = if (v.goal.target <= 0) 100 else ((v.saved * 100) / v.goal.target).toInt().coerceIn(0, 100)
            val monthly =
                v.goal.due?.takeIf { v.left > 0 }?.let { due ->
                    val months = ChronoUnit.MONTHS.between(now, YearMonth.from(due)).coerceAtLeast(1)
                    ceilDiv(v.left, months)
                }
            val eta =
                when {
                    v.left == 0L -> now
                    pace <= 0 -> null
                    else -> now.plusMonths(ceilDiv(ahead, pace))
                }
            GoalPlan(v, percent, monthly, eta)
        }
    }

    private fun ceilDiv(
        a: Long,
        b: Long,
    ) = (a + b - 1) / b
}
