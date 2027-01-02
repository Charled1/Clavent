package dev.clavent.goals.ui

import android.content.res.Resources
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.goals.FreeKind
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalHint
import dev.clavent.goals.GoalState
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.Reading
import dev.clavent.goals.Step
import dev.clavent.goals.Stops
import dev.clavent.goals.Unknown
import dev.clavent.goals.Verdict
import dev.clavent.goals.Who
import java.text.NumberFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

/** How a goal may be painted. Only what the records carry is [GOOD]; "not known" is never painted as going well. */
internal enum class Tone { GOOD, LATE, QUIET }

/** What the records say about a goal, in the user's language. The numbers come from [Reading] only. */
internal class GoalWords(
    private val res: Resources,
    val look: MoneyLook,
    private val today: LocalDate,
    private val locale: Locale = Locale.getDefault(),
) {
    fun number(v: Double): String = NumberFormat.getIntegerInstance(locale).format(v.roundToLong())

    private fun money(v: Double) = look.lira(v.roundToLong())

    private fun about(v: Double) = look.about(v.roundToLong())

    private fun count(
        id: Int,
        n: Int,
        vararg rest: Any,
    ) = res.getQuantityString(id, n, n, *rest)

    fun tone(
        goal: Goal,
        r: Reading?,
    ): Tone =
        when {
            goal.state == GoalState.STOPPED -> Tone.LATE
            goal.state == GoalState.QUEUED || goal.state == GoalState.PAUSED -> Tone.QUIET
            r == null -> Tone.QUIET
            r.verdict == Verdict.BEHIND -> Tone.LATE
            r.verdict == Verdict.UNKNOWN -> Tone.QUIET
            else -> Tone.GOOD
        }

    /** One or two words on the right of a goal's name. */
    fun verdict(
        goal: Goal,
        r: Reading?,
    ): String =
        res.getString(
            when {
                goal.state == GoalState.QUEUED -> R.string.goals_queued
                goal.state == GoalState.PAUSED -> R.string.goals_paused
                goal.state == GoalState.STOPPED -> R.string.goals_stopped
                goal.state == GoalState.WATCHING && r != null && r.verdict == Verdict.UNKNOWN -> R.string.goals_watching
                r == null -> R.string.goals_reading
                r.verdict == Verdict.DONE -> R.string.goals_done
                r.verdict == Verdict.ON_TRACK -> R.string.goals_on_track
                r.verdict == Verdict.BEHIND -> R.string.goals_behind
                else -> unknown(r.unknown)
            },
        )

    private fun unknown(u: Unknown?) =
        when (u) {
            Unknown.TOO_EARLY -> R.string.goals_early
            Unknown.NO_SOURCE -> R.string.goals_no_source
            Unknown.PLAN_ONLY -> R.string.goals_plan_only
            Unknown.NO_RECORD, null -> R.string.goals_no_record
        }

    /** The number itself, under the goal's name. */
    fun status(
        goal: Goal,
        r: Reading?,
    ): String {
        val value = r?.value
        val target = r?.target
        return when {
            r == null -> ""
            goal.meter.kind == MeterKind.CALENDAR || goal.meter.kind == MeterKind.SPORTS ->
                r.planned.firstOrNull()?.let { res.getString(R.string.goals_status_planned, look.day(it)) } ?: res.getString(R.string.goals_status_no_plan)
            goal.meter.kind == MeterKind.USER_WORD && goal.meter.perWeek == null ->
                r.lastRecord?.let { res.getString(R.string.goals_status_said, look.day(it)) } ?: res.getString(R.string.goals_status_unsaid)
            value == null || target == null -> res.getString(R.string.goals_status_unread)
            else ->
                when (goal.meter.kind) {
                    MeterKind.SAVING, MeterKind.CATEGORY_LIMIT -> res.getString(R.string.goals_status_money, money(value), money(target))
                    MeterKind.STEPS_DONE -> count(R.plurals.goals_status_steps, target.toInt(), value.toInt())
                    MeterKind.PHONE_LEFT -> count(R.plurals.goals_status_left, value.toInt(), number(value))
                    else -> res.getString(R.string.goals_status_days, value.toInt(), target.toInt())
                }
        }
    }

    /** The goal page's one conclusion. */
    fun headline(
        goal: Goal,
        r: Reading?,
    ): String {
        val value = r?.value
        val target = r?.target
        return when {
            goal.state == GoalState.STOPPED -> res.getString(R.string.goals_head_stopped)
            goal.state == GoalState.DROPPED -> res.getString(R.string.goals_head_dropped)
            goal.state == GoalState.DONE || r?.verdict == Verdict.DONE -> res.getString(if (goal.byWord) R.string.goals_head_done_word else R.string.goals_head_done)
            r == null -> res.getString(R.string.goals_reading)
            r.unknown == Unknown.NO_SOURCE -> res.getString(R.string.goals_head_no_source)
            r.unknown == Unknown.PLAN_ONLY ->
                r.planned.firstOrNull()?.let { res.getString(R.string.goals_head_planned, look.day(it)) } ?: res.getString(R.string.goals_head_no_plan)
            value == null || target == null -> res.getString(R.string.goals_head_ask)
            else -> measured(goal, r, value, target)
        }
    }

    private fun measured(
        goal: Goal,
        r: Reading,
        value: Double,
        target: Double,
    ): String {
        val late = r.verdict == Verdict.BEHIND
        return when (goal.meter.kind) {
            MeterKind.SAVING ->
                when (r.verdict) {
                    Verdict.BEHIND -> res.getString(R.string.goals_head_saving_late, money(target))
                    Verdict.ON_TRACK -> res.getString(R.string.goals_head_saving_ok, money(target))
                    else -> res.getString(R.string.goals_head_saving_early, money(value))
                }
            MeterKind.CATEGORY_LIMIT ->
                when {
                    value > target -> res.getString(R.string.goals_head_limit_over, goal.meter.source, money(value - target))
                    late -> res.getString(R.string.goals_head_limit_late, goal.meter.source, money(target))
                    else -> res.getString(R.string.goals_head_limit_ok, goal.meter.source)
                }
            MeterKind.STEPS_DONE -> {
                val done = count(R.plurals.goals_status_steps, target.toInt(), value.toInt())
                if (late) res.getString(R.string.goals_head_steps_late, done) else done
            }
            MeterKind.PHONE_LEFT -> count(R.plurals.goals_head_left, value.toInt(), number(value))
            else ->
                if (r.unknown == null) {
                    res.getString(R.string.goals_head_days, value.toInt(), target.toInt())
                } else {
                    res.getString(R.string.goals_head_days_open)
                }
        }
    }

    /** Where the number comes from, what the replayed past makes likely, and plainly when next to nothing does. */
    fun sentence(
        goal: Goal,
        r: Reading?,
    ): String {
        val slim = goal.state.open && goal.state != GoalState.STOPPED && Stops.hopeless(r)
        return listOf(said(goal, r), if (slim) res.getString(R.string.goals_say_hopeless) else "").filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun said(
        goal: Goal,
        r: Reading?,
    ): String {
        if (r == null) return ""
        val value = r.value
        val target = r.target
        return when (goal.meter.kind) {
            MeterKind.CALENDAR -> res.getString(R.string.goals_say_calendar)
            MeterKind.SPORTS -> res.getString(R.string.goals_say_sports)
            MeterKind.USER_WORD -> if (goal.meter.perWeek == null) res.getString(R.string.goals_say_word) else days(r)
            MeterKind.DAYS_PER_WEEK -> days(r)
            MeterKind.STEPS_DONE -> goal.due?.let { res.getString(R.string.goals_say_due, look.day(it)) }.orEmpty()
            else -> if (value == null || target == null) "" else amount(goal, r, value, target)
        }
    }

    private fun days(r: Reading): String {
        if (r.unknown == Unknown.NO_SOURCE) return res.getString(R.string.goals_say_no_daily)
        val known = r.days.count { it.met != null }
        val none = r.days.size - known
        val first = count(R.plurals.goals_say_known, known, r.days.count { it.met == true })
        return if (none == 0) first else "$first " + count(R.plurals.goals_say_unknown, none)
    }

    private fun amount(
        goal: Goal,
        r: Reading,
        value: Double,
        target: Double,
    ): String {
        val money = goal.meter.kind != MeterKind.PHONE_LEFT
        val end = r.ahead.lastOrNull()
        val say: (Double) -> String = { if (money) about(it) else number(it) }
        val parts = mutableListOf<String>()
        if (goal.meter.kind == MeterKind.SAVING) parts += res.getString(R.string.goals_say_saved, money(value))
        if (goal.meter.kind == MeterKind.CATEGORY_LIMIT) parts += res.getString(R.string.goals_say_spent, money(value), money(target))
        if (end != null) {
            parts += res.getString(R.string.goals_say_range, look.day(end.date), say(end.low), say(end.high))
            if (goal.meter.kind == MeterKind.SAVING && end.mid > 0 && end.mid < target) {
                val months = ceil(ChronoUnit.DAYS.between(today, end.date) / MONTH).coerceAtLeast(1.0)
                // Rounded up: a little too much still makes it.
                val more = ceil((target - end.mid) / months / HUNDRED_LIRA) * HUNDRED_LIRA
                parts += res.getString(R.string.goals_say_needs, money(more))
            }
        } else if (r.unknown == Unknown.TOO_EARLY) {
            parts += res.getString(R.string.goals_say_early)
        }
        return parts.joinToString(" ")
    }

    fun title(h: GoalHint): String =
        when (h) {
            is GoalHint.Saving -> res.getString(R.string.goals_hint_saving, h.name)
            is GoalHint.Photos -> count(R.plurals.goals_hint_photos, h.count, number(h.count.toDouble()))
        }

    fun detail(h: GoalHint): String = res.getString(if (h is GoalHint.Saving) R.string.goals_hint_saving_text else R.string.goals_hint_photos_text)

    fun prompt(h: GoalHint): String =
        when (h) {
            is GoalHint.Saving -> res.getString(R.string.goals_hint_saving_prompt, h.name)
            is GoalHint.Photos -> res.getString(R.string.goals_hint_photos_prompt)
        }

    fun meter(m: Meter): String =
        when (m.kind) {
            MeterKind.SAVING -> res.getString(R.string.goals_meter_saving)
            MeterKind.CATEGORY_LIMIT -> res.getString(R.string.goals_meter_limit, m.source)
            MeterKind.DAYS_PER_WEEK -> count(R.plurals.goals_meter_days, m.perWeek ?: 0, metric(m.source))
            MeterKind.STEPS_DONE -> res.getString(R.string.goals_meter_steps)
            MeterKind.PHONE_LEFT -> res.getString(R.string.goals_meter_left, counted(m.source))
            MeterKind.CALENDAR -> res.getString(R.string.goals_meter_calendar, m.source)
            MeterKind.SPORTS -> res.getString(R.string.goals_meter_sports, m.source)
            MeterKind.USER_WORD -> res.getString(R.string.goals_meter_word)
        }

    /** What "Başla" will write into an area, said before it does; null when it writes nothing there. */
    fun onStart(goal: Goal): String? {
        val m = goal.meter
        val wish = m.wish?.takeIf { m.unlinked } ?: return null
        return when (m.kind) {
            MeterKind.SAVING -> res.getString(R.string.goals_start_saving, m.source, money(wish))
            MeterKind.CATEGORY_LIMIT -> res.getString(R.string.goals_start_limit, m.source, money(wish))
            else -> res.getString(R.string.goals_start_daily, metric(m.source), daily(m.source, wish))
        }
    }

    private fun daily(
        key: String,
        value: Double,
    ): String {
        val n = value.toInt()
        return when {
            key == "water" -> res.getString(R.string.goals_ml, number(value))
            key == "steps" -> count(R.plurals.goals_steps, n, number(value))
            n % HOUR == 0 -> count(R.plurals.goals_hours, n / HOUR)
            else -> count(R.plurals.goals_minutes, n)
        }
    }

    /** A step in one line: what, who and when. */
    fun step(s: Step): String {
        val who = res.getString(if (s.who == Who.AGENT) R.string.goals_who_agent else R.string.goals_who_user)
        val often = s.every?.let { count(R.plurals.goals_step_every, it).replaceFirstChar { c -> c.lowercase(locale) } }
        return s.text + " (" + listOfNotNull(who, s.day?.let(look::day), often).joinToString() + ")"
    }

    /** Written from the closed list, so the card cannot promise less than the goal may do. */
    fun free(kinds: Set<FreeKind>): String =
        if (kinds.isEmpty()) {
            res.getString(R.string.goals_free_none)
        } else {
            FreeKind.entries.filter { it in kinds }.joinToString { res.getString(name(it)) }.replaceFirstChar { it.titlecase(locale) } + "."
        }

    fun name(kind: FreeKind): Int =
        when (kind) {
            FreeKind.READ -> R.string.goals_free_read
            FreeKind.REMIND -> R.string.goals_free_remind
            FreeKind.CALENDAR -> R.string.goals_free_calendar
            FreeKind.DRAFT -> R.string.goals_free_draft
        }

    fun often(plan: Plan): String = count(R.plurals.goals_card_look, (plan.steps.mapNotNull { it.every } + plan.every).min())

    private fun metric(key: String): String =
        res.getString(
            when (key) {
                "water" -> R.string.goals_metric_water
                "steps" -> R.string.goals_metric_steps
                else -> R.string.goals_metric_sleep
            },
        )

    private fun counted(key: String): String =
        res.getString(
            when (key) {
                "screenshots" -> R.string.goals_count_screenshots
                "downloads" -> R.string.goals_count_downloads
                else -> R.string.goals_count_photos
            },
        )

    private companion object {
        const val MONTH = 30.4
        const val HOUR = 60
        val HUNDRED_LIRA: Double get() = 100.0 * Money.one
    }
}
