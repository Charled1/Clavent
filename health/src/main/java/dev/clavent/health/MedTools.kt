package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** ADR-0045 slice 2: medicines and supplements. Clavent adds and ends them; deleting always asks (user decision). */
fun medTools(
    book: HealthBook,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    /** Reschedules the reminders. */
    onChange: () -> Unit,
    modelMayRead: () -> Boolean,
    deleteTitle: () -> String,
): List<PhoneTool> {
    val env = MedEnv(book, clock, zone, onChange, modelMayRead)
    return listOf(MedAddTool(env), MedListTool(env, modelMayRead), MedEndTool(env), MedLogTool(env), MedDeleteTool(env, deleteTitle))
}

private const val GROUP = "health"
private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_HM = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal class MedEnv(
    val book: HealthBook,
    val clock: () -> Long,
    val zone: ZoneId,
    val onChange: () -> Unit,
    val modelMayRead: () -> Boolean,
) {
    fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()

    fun dayStart(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Names the caller did not say are the user's own, so they follow the health switch. */
    private suspend fun names(
        before: String,
        meds: List<Med>,
    ) = if (HealthShare.closed(modelMayRead)) "" else before + meds.joinToString { it.name }.ifEmpty { "none" }

    /** The one med whose name contains [q] (case-insensitive); an exact name wins over partial ones. */
    suspend fun find(q: String): Result<Med> {
        val all = book.meds()
        val needle = q.trim().lowercase()
        all.firstOrNull { it.name.lowercase() == needle }?.let { return Result.success(it) }
        val hits = all.filter { needle in it.name.lowercase() }
        return when (hits.size) {
            1 -> Result.success(hits[0])
            0 -> Result.failure(IllegalArgumentException("no medicine or supplement named \"$q\"" + names("; known: ", all)))
            else -> Result.failure(IllegalArgumentException("\"$q\" matches ${hits.size} of them" + names(": ", hits) + "; give the full name"))
        }
    }
}

private class MedAddTool(
    private val env: MedEnv,
) : SimpleTool(
        "health_med_add",
        GROUP,
        Risk.WRITE,
        "Add a medicine or supplement the user takes, with its reminder schedule. schedule: \"daily\", \"days:mon,thu\" " +
            "or \"every:3\" (every 3 days from the start). times: \"09:15\" or \"09:15,21:00\". Optional start date " +
            "(default today) and either end date or weeks. Ask the user for the time if they did not say it. Never suggest " +
            "a medicine or a dose.",
        {
            string("kind", "medicine or supplement", required = true, enum = MedKind.entries.map { it.key })
            string("name", "Name as the user says it, e.g. \"Ramipril\", \"D3 vitamini\"", required = true)
            string("dose", "Dose as written on the box, e.g. \"5 mg\", \"50 000 IU\"", required = true)
            string("schedule", "daily | days:mon,thu | every:N", required = true)
            string("times", "Reminder times, e.g. \"09:15\" or \"09:15,21:00\"", required = true)
            string("start", "First day, ISO \"2026-12-05\"; default today")
            string("end", "Last day, ISO \"2027-01-30\"")
            integer("weeks", "Instead of end: how many weeks from the start")
            string("note", "Short note, e.g. \"after breakfast\"")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val kind = MedKind.byKey(args.reqStr("kind")) ?: return ToolResult("kind must be medicine or supplement", Effect.FAILED)
        val freq = MedFrequency.parse(args.reqStr("schedule")).getOrElse { return ToolResult("Not added: ${it.message}", Effect.FAILED) }
        val times = MedFrequency.times(args.reqStr("times")).getOrElse { return ToolResult("Not added: ${it.message}", Effect.FAILED) }
        val start =
            args.str("start")?.takeIf { it.isNotBlank() }?.let {
                runCatching { LocalDate.parse(it.trim()) }.getOrElse { return ToolResult("Not added: start must look like 2026-12-05", Effect.FAILED) }
            } ?: env.today()
        val end =
            args.str("end")?.takeIf { it.isNotBlank() }?.let {
                runCatching { LocalDate.parse(it.trim()) }.getOrElse { return ToolResult("Not added: end must look like 2027-01-30", Effect.FAILED) }
            } ?: args.int("weeks")?.takeIf { it in 1..520 }?.let { start.plusWeeks(it.toLong()) }
        if (end != null && end.isBefore(start)) return ToolResult("Not added: the end is before the start", Effect.FAILED)
        val name = args.reqStr("name").trim()
        val m =
            Med(
                kind = kind,
                name = name,
                dose = args.reqStr("dose").trim(),
                frequency = freq,
                times = times,
                start = start,
                end = end,
                note = args.str("note")?.trim()?.takeIf { it.isNotEmpty() },
            )
        env.book.saveMed(m)
        env.onChange()
        return ToolResult("Added ${kind.key} ${m.name} ${m.dose}: ${freq.text()} at ${times.joinToString(",") { HM.format(it) }} from $start" + (end?.let { " until $it" } ?: ""), Effect.CHANGED)
    }
}

private class MedListTool(
    private val env: MedEnv,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_med_list",
        GROUP,
        Risk.READ,
        "The user's medicines and supplements: schedule, today's doses (taken, skipped, missed, due), the next dose and " +
            "the last 30 days' adherence. Numbers only; never advise on a medicine.",
        {},
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (HealthShare.closed(modelMayRead)) return ToolResult(HealthShare.KEPT, Effect.FAILED)
        val meds = env.book.meds()
        if (meds.isEmpty()) return ToolResult(untrusted("health", "No medicines or supplements recorded."), Effect.NO_CHANGE)
        val now = env.clock()
        val today = env.today()
        val logs = env.book.doses(now - 31 * 86_400_000L, now + 86_400_000L)
        val lines =
            meds.map { m ->
                val head =
                    "${m.name} ${m.dose} · ${m.kind.key} · ${m.frequency.text()} ${m.times.joinToString(",") { HM.format(it) }} · from ${m.start}" + (
                        m.end?.takeIf {
                            !it.isBefore(m.start)
                        }?.let { " until $it" } ?: ""
                    )
                if (m.end != null && m.end.isBefore(today)) return@map "$head · ended"
                val doses =
                    MedSchedule.dues(m, env.dayStart(today), env.dayStart(today.plusDays(1)), env.zone).joinToString(", ") { d ->
                        "${HM.format(Instant.ofEpochMilli(d).atZone(env.zone))} ${MedSchedule.state(m.id, d, logs, now).name.lowercase()}"
                    }
                val next = MedSchedule.next(listOf(m), now, env.zone)?.second?.let { DAY_HM.format(Instant.ofEpochMilli(it).atZone(env.zone)) }
                val adherence = MedSchedule.adherence(m, logs, now - 30 * 86_400_000L, now, env.zone)
                listOfNotNull(
                    head,
                    doses.takeIf { it.isNotEmpty() }?.let { "today $it" },
                    next?.let { "next $it" },
                    adherence?.let { "30-day adherence $it%" },
                ).joinToString(" · ")
            }
        return ToolResult(untrusted("health", lines.joinToString("\n")), Effect.NO_CHANGE)
    }
}

private class MedEndTool(
    private val env: MedEnv,
) : SimpleTool(
        "health_med_end",
        GROUP,
        Risk.WRITE,
        "The user stopped a medicine or supplement: no more reminders from now on, today included; it stays in the history.",
        { string("name", "Its name", required = true) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val m = env.find(args.reqStr("name")).getOrElse { return ToolResult(it.message ?: "not found", Effect.FAILED) }
        val today = env.today()
        // Ends before today: no dose of today is reminded or counted any more (one that starts later never begins).
        env.book.saveMed(m.copy(end = maxOf(m.start, today).minusDays(1)))
        env.onChange()
        return ToolResult("Ended ${m.name}; no more reminders, today included.", Effect.CHANGED)
    }
}

private class MedLogTool(
    private val env: MedEnv,
) : SimpleTool(
        "health_med_log",
        GROUP,
        Risk.WRITE,
        "Mark a dose of today taken or skipped (the user said \"D3'ü aldım\"). Without time, the open dose closest to now.",
        {
            string("name", "Its name", required = true)
            string("status", "taken or skipped", required = true, enum = listOf("taken", "skipped"))
            string("time", "Which of today's doses, e.g. \"21:00\"")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val m = env.find(args.reqStr("name")).getOrElse { return ToolResult(it.message ?: "not found", Effect.FAILED) }
        val status = if (args.reqStr("status").trim().lowercase() == "skipped") DoseStatus.SKIPPED else DoseStatus.TAKEN
        val now = env.clock()
        val today = env.today()
        val dues = MedSchedule.dues(m, env.dayStart(today), env.dayStart(today.plusDays(1)), env.zone)
        if (dues.isEmpty()) return ToolResult("${m.name} has no dose today.", Effect.FAILED)
        val pick =
            args.str("time")?.takeIf { it.isNotBlank() }?.let { t ->
                val want = runCatching { LocalTime.parse(t.trim()) }.getOrNull() ?: return ToolResult("time must look like 21:00", Effect.FAILED)
                dues.firstOrNull { Instant.ofEpochMilli(it).atZone(env.zone).toLocalTime() == want }
                    ?: return ToolResult("${m.name} has no dose at $t today", Effect.FAILED)
            } ?: run {
                val logs = env.book.doses(dues.first(), dues.last())
                val open = dues.filter { d -> logs.none { it.medId == m.id && it.dueAt == d } }
                (open.ifEmpty { dues }).minBy { abs(it - now) }
            }
        env.book.logDose(DoseLog(medId = m.id, dueAt = pick, status = status, at = now))
        env.onChange()
        return ToolResult("${m.name} ${HM.format(Instant.ofEpochMilli(pick).atZone(env.zone))} dose: ${status.name.lowercase()}", Effect.CHANGED)
    }
}

private class MedDeleteTool(
    private val env: MedEnv,
    private val title: () -> String,
) : SimpleTool(
        "health_med_delete",
        GROUP,
        Risk.SENSITIVE,
        "Delete a medicine or supplement and its dose history. Always asks the user. To stop one, use health_med_end instead.",
        { string("name", "Its name", required = true) },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val m = env.find(args.reqStr("name")).getOrElse { return ToolResult(it.message ?: "not found", Effect.FAILED) }
        if (!ctx.requestApproval(title(), "${m.name} ${m.dose}")) return ToolResult("The user kept ${m.name}.", Effect.NEEDS_USER)
        env.book.deleteMed(m.id)
        env.onChange()
        return ToolResult("Deleted ${m.name} and its dose history.", Effect.CHANGED)
    }
}
