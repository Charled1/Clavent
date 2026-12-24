package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

fun weekTools(
    desk: WeekDesk,
    prefs: HealthPrefs,
    modelMayRead: () -> Boolean,
    /** The reminders follow a change at once. */
    onChange: () -> Unit,
): List<PhoneTool> = listOf(WeekTool(desk, prefs, modelMayRead, onChange))

private class WeekTool(
    private val desk: WeekDesk,
    private val prefs: HealthPrefs,
    private val modelMayRead: () -> Boolean,
    private val onChange: () -> Unit,
) : SimpleTool(
        "health_week",
        "health",
        Risk.WRITE,
        "The blood pressure measuring week: seven days with the upper-arm cuff, twice in the morning and twice in the evening; " +
            "the phone reminds, averages (without the first day) and puts it on the doctor page. action: \"status\"; \"start\" " +
            "(when the user wants one; date only for a later start); \"stop\"; \"plan\" changes how often and when it comes " +
            "(every_days, weekday, morning, evening, offers; only the ones given change); \"undo\" puts the plan before your " +
            "last change back. Always tell the user what you changed in the plan. A doctor's own schedule goes before this one.",
        {
            string("action", "What to do", required = true, enum = ACTIONS)
            string("date", "First day of the week to start, \"2026-12-28\"; default today")
            integer("every_days", "Days from one week's start to the next, ${WeekPlan.EVERY.first}-${WeekPlan.EVERY.last}")
            string("weekday", "The day a week starts on, or \"any\"", enum = WEEKDAYS)
            string("morning", "Morning reminder, \"08:00\" (04:00-11:30)")
            string("evening", "Evening reminder, \"21:00\" (12:00-23:30)")
            boolean("offers", "Whether the phone says when the next week is due")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (!prefs.tracked(HealthMetric.BLOOD_PRESSURE)) return ToolResult("NOT_TRACKED: the user does not track blood pressure.", Effect.FAILED)
        return when (args.reqStr("action")) {
            "status" -> ToolResult(status(), Effect.NO_CHANGE)
            "start" -> start(args)
            "stop" -> stop()
            "plan" -> plan(args)
            "undo" -> {
                if (!desk.undo()) return ToolResult("There is no change of the plan to undo.", Effect.NO_CHANGE)
                changed("The plan before your change is back. ")
            }
            else -> ToolResult("action must be one of ${ACTIONS.joinToString()}", Effect.FAILED)
        }
    }

    private suspend fun start(args: Args): ToolResult {
        val state = desk.state()
        val day =
            args.str("date")?.trim()?.takeIf { it.isNotEmpty() }?.let {
                val date = runCatching { LocalDate.parse(it) }.getOrNull() ?: return failed("date must look like 2026-12-28.")
                if (date < state.today || date > state.today.plusDays(AHEAD_DAYS)) return failed("date must be today or within $AHEAD_DAYS days.")
                date
            }
        if (state.running) return ToolResult("A measuring week is already running. " + status(), Effect.NO_CHANGE)
        val from = desk.start(day)
        return changed("The measuring week starts on $from. ")
    }

    private suspend fun stop(): ToolResult {
        val state = desk.state()
        if (!state.running && !state.planned) return ToolResult("No measuring week is running or planned.", Effect.NO_CHANGE)
        desk.stop()
        return changed("The measuring week is stopped; its readings stay. ")
    }

    private suspend fun plan(args: Args): ToolResult {
        val old = desk.state().memory.plan
        val every = args.int("every_days")
        if (every != null && every !in WeekPlan.EVERY) return failed("every_days must be ${WeekPlan.EVERY.first}-${WeekPlan.EVERY.last}.")
        val weekday = args.str("weekday")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (weekday != null && weekday !in WEEKDAYS) return failed("weekday must be one of ${WEEKDAYS.joinToString()}.")
        val morning = time(args, "morning", WeekPlan.MORNINGS).getOrElse { return failed(it.message.orEmpty()) }
        val evening = time(args, "evening", WeekPlan.EVENINGS).getOrElse { return failed(it.message.orEmpty()) }
        val new =
            old.copy(
                everyDays = every ?: old.everyDays,
                weekday = if (weekday == null) old.weekday else WEEKDAYS.indexOf(weekday).takeIf { it > 0 }?.let(DayOfWeek::of),
                morning = morning ?: old.morning,
                evening = evening ?: old.evening,
                offers = args.bool("offers") ?: old.offers,
            )
        if (!desk.change(new)) return ToolResult("Nothing changed. " + status(), Effect.NO_CHANGE)
        return changed("The plan is changed; tell the user. They can undo it on Health > Blood pressure, you with action undo. ")
    }

    private fun time(
        args: Args,
        key: String,
        allowed: ClosedRange<LocalTime>,
    ): Result<LocalTime?> {
        val text = args.str(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return Result.success(null)
        val t = runCatching { LocalTime.parse(text) }.getOrNull()?.takeIf { it in allowed }
        return if (t == null) Result.failure(IllegalArgumentException("$key must be between ${allowed.start} and ${allowed.endInclusive}.")) else Result.success(t)
    }

    private fun failed(why: String) = ToolResult("Nothing changed: $why", Effect.FAILED)

    private suspend fun changed(said: String): ToolResult {
        onChange()
        return ToolResult(said + status(), Effect.CHANGED)
    }

    private suspend fun status(): String {
        val s = desk.state()
        val p = s.memory.plan
        val rhythm =
            "Plan: every ${p.everyDays} days" + (p.weekday?.let { ", from a ${it.name.lowercase()}" } ?: "") +
                ", reminders at ${p.morning} and ${p.evening}" + if (p.offers) "." else ", the phone does not offer the next one."
        val week = s.week
        val now =
            when {
                week == null -> "No measuring week yet."
                s.running -> "Day ${s.day} of ${CuffWeek.DAYS} is running, until ${week.end}."
                s.planned -> "Planned for ${week.start}."
                else -> "The last one ran from ${week.start}" + if (s.memory.stopped) " and was stopped." else " to ${week.end}."
            }
        val next = if (!s.running && !s.planned) s.next?.let { " Next one due $it." }.orEmpty() else ""
        return "$now$next $rhythm" + if (week != null && !s.running && !s.planned) "\n" + averages(week) else ""
    }

    private suspend fun averages(week: CuffWeek): String {
        if (HealthShare.closed(modelMayRead)) return "Its averages are on Health > Blood pressure. " + HealthShare.KEPT
        if (!week.enough) return "Too few days (${week.days}) for an average."
        val text = { r: Reading? -> r?.let { HealthFormat.value(HealthMetric.BLOOD_PRESSURE, it) } ?: "not measured" }
        return untrusted("health", "Averages without the first day: morning ${text(week.average(false))}, evening ${text(week.average(true))}")
    }

    private companion object {
        val ACTIONS = listOf("status", "start", "stop", "plan", "undo")
        val WEEKDAYS = listOf("any", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        const val AHEAD_DAYS = 30L
    }
}
