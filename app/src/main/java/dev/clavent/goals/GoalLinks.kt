package dev.clavent.goals

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.MainMoneyService
import dev.clavent.budget.Money
import dev.clavent.diag.DiagLog
import dev.clavent.health.GOAL_METRICS
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthPrefs
import dev.clavent.money.MoneyBook
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import kotlin.math.roundToLong

/** Ties a goal to the record it is measured by. What is there already is linked, never copied. */
class GoalLinks(
    private val money: MainMoneyService,
    private val book: MoneyBook,
    private val prefs: HealthPrefs,
    private val share: (Area) -> Share,
    private val setLimit: (String, Long) -> Boolean,
    private val budgetChanged: () -> Unit,
    private val teams: () -> List<String>,
    private val count: (String) -> Int?,
    private val today: () -> LocalDate = LocalDate::now,
) : GoalPlaces {
    override suspend fun find(ask: MeterAsk): Found {
        val area = ask.kind.area
        if (area != null && share(area) == Share.OFF) {
            return Found.Not("OFF: the user keeps ${area.setting} closed to Proaktif and goals, so it cannot be measured there. Say so, or use user_word.")
        }
        return when (ask.kind) {
            MeterKind.SAVING -> saving(ask)
            MeterKind.CATEGORY_LIMIT -> category(ask)
            MeterKind.DAYS_PER_WEEK -> days(ask)
            MeterKind.STEPS_DONE -> Found.Tied(Meter(ask.kind))
            MeterKind.PHONE_LEFT -> left(ask)
            MeterKind.CALENDAR -> if (ask.source.isEmpty()) Found.Not("INVALID: source is required: words of the event's title.") else Found.Tied(Meter(ask.kind, ask.source))
            MeterKind.SPORTS -> team(ask)
            MeterKind.USER_WORD ->
                if (ask.perWeek != null && ask.perWeek !in WEEK) Found.Not(PER_WEEK) else Found.Tied(Meter(ask.kind, perWeek = ask.perWeek))
        }
    }

    private fun saving(ask: MeterAsk): Found {
        if (ask.source.isEmpty()) return Found.Not("INVALID: source is required: the saving goal's name.")
        val old = money.data.goals().firstOrNull { it.name.same(ask.source) }
        val wish = ask.amount?.let(::kurus)
        return when {
            old != null && wish != null && wish != old.target -> {
                val now = if (share(Area.BUDGET) == Share.MODEL) " (${Money.format(old.target)} ${Money.unit})" else ""
                Found.Not("EXISTS: the budget has a saving goal with this name and its own target$now. Leave amount out to use it, or give the new one another name.")
            }
            old != null -> Found.Tied(Meter(ask.kind, old.id.toString()))
            wish == null || wish <= 0 ->
                Found.Not(
                    "NOT_FOUND: the budget has no saving goal with this name${names(money.data.goals().map { it.name })}. For a new one send amount, the target in lira.",
                )
            else -> Found.Tied(Meter(ask.kind, ask.source.take(NAME), wish = wish.toDouble()))
        }
    }

    private fun category(ask: MeterAsk): Found {
        val all = book.view(today()).categories
        val own =
            all.firstOrNull { it.name.same(ask.source) }
                ?: return Found.Not("NOT_FOUND: source must be a spending category the budget uses${names(all.map { it.name })}.")
        val wish = ask.amount?.let(::kurus)
        return when {
            wish != null && wish <= 0 -> Found.Not("INVALID: amount must be above 0.")
            wish == null && own.limit == null -> Found.Not("INVALID: this category has no limit yet; send amount, the limit in the user's currency.")
            else -> Found.Tied(Meter(ask.kind, own.name, wish = wish?.takeIf { it != own.limit }?.toDouble()))
        }
    }

    private fun days(ask: MeterAsk): Found {
        val metric = HealthMetric.byKey(ask.source)?.takeIf { it in GOAL_METRICS } ?: return Found.Not("INVALID: source must be water, steps or sleep.")
        if (!prefs.tracked(metric)) return Found.Not("NOT_TRACKED: the user does not track ${metric.key}; there would be no record. Say so, or use user_word.")
        if (ask.perWeek == null || ask.perWeek !in WEEK) return Found.Not(PER_WEEK)
        val now = prefs.goal(metric)
        val wish = ask.amount
        return when {
            wish != null && wish <= 0 -> Found.Not("INVALID: amount must be above 0.")
            wish == null && now == null -> Found.Not("INVALID: there is no daily ${metric.key} goal in Health yet; send amount in ${metric.unit}.")
            else -> Found.Tied(Meter(ask.kind, metric.key, ask.perWeek, wish?.takeIf { it != now }))
        }
    }

    private fun left(ask: MeterAsk): Found =
        when {
            ask.source !in GoalRecords.COUNTED -> Found.Not("INVALID: source must be ${GoalRecords.COUNTED.joinToString()}.")
            count(ask.source) == null -> Found.Not("NO_PERMISSION: the phone does not let the app count these files. The user can allow it on the permissions page.")
            else -> Found.Tied(Meter(ask.kind, ask.source, wish = (ask.amount ?: 0.0).coerceAtLeast(0.0)))
        }

    private fun team(ask: MeterAsk): Found {
        val own = teams().firstOrNull { it.same(ask.source) }
        return if (own == null) Found.Not("NOT_FOUND: source must be a team the user follows in Spor: ${teams().joinToString().ifEmpty { "none yet" }}.") else Found.Tied(Meter(ask.kind, own))
    }

    /** Names are the user's data too, so they are offered only where the budget may go to the model. */
    private fun names(all: List<String>): String = if (share(Area.BUDGET) == Share.MODEL && all.isNotEmpty()) " (it has: ${all.joinToString()})" else ""

    override suspend fun link(goal: Goal): Goal? =
        try {
            val m = goal.meter
            val wish = m.wish
            when {
                wish == null || m.kind == MeterKind.PHONE_LEFT -> goal
                m.kind == MeterKind.SAVING -> {
                    // A start that was cut off after the write finds its own record here instead of making a second one.
                    val made = money.data.goals().firstOrNull { it.name.same(m.source) && it.target == wish.roundToLong() }
                    val id = made?.id ?: money.addGoal(m.source, "other", wish.roundToLong(), goal.due, null)
                    budgetChanged()
                    goal.copy(meter = m.copy(source = id.toString(), wish = null))
                }
                m.kind == MeterKind.CATEGORY_LIMIT ->
                    if (setLimit(m.source, wish.roundToLong())) {
                        budgetChanged()
                        goal.copy(meter = m.copy(wish = null))
                    } else {
                        null
                    }
                m.kind == MeterKind.DAYS_PER_WEEK -> {
                    HealthMetric.byKey(m.source)?.let { prefs.accept(it, wish) }
                    goal.copy(meter = m.copy(wish = null))
                }
                else -> goal
            }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (e: Exception) {
            DiagLog.error("goals", "link failed", e)
            null
        }

    /** Lowers the target of the linked saving goal; never raises it, and never touches another one. */
    fun shrink(
        goal: Goal,
        target: Long,
    ): Boolean {
        val own = money.data.goals().firstOrNull { goal.meter.kind == MeterKind.SAVING && it.id.toString() == goal.meter.source } ?: return false
        if (target !in 1 until own.target) return false
        money.data.updateGoal(own.copy(target = target))
        budgetChanged()
        return true
    }

    private fun String.same(other: String) = SuggestionRules.fold(trim()) == SuggestionRules.fold(other.trim())

    private fun kurus(lira: Double): Long = (lira * LIRA).roundToLong()

    private companion object {
        val LIRA: Long get() = Money.one
        const val NAME = 60
        val WEEK = 1..7
        const val PER_WEEK = "INVALID: per_week must be 1 to 7."
    }
}
