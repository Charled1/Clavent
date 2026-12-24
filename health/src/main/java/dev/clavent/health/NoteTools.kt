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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** ADR-0045 slice 4: the health file's complaints, reports and doctor notes, and the mind tab's stress. */
fun noteTools(
    book: HealthBook,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    /** ADR-0100: off means the file's words stay on the phone. */
    modelMayRead: () -> Boolean,
    deleteTitle: () -> String,
): List<PhoneTool> {
    val env = NoteEnv(book, clock, zone)
    return listOf(NoteAddTool(env), StressTool(env), NotesTool(env, modelMayRead), NoteEndTool(env, modelMayRead), NoteDeleteTool(env, deleteTitle))
}

private const val GROUP = "health"
private val DAY_HM = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val FILE_TYPES = listOf(EntryType.COMPLAINT, EntryType.REPORT, EntryType.DOCTOR_NOTE, EntryType.QUESTION)

internal class NoteEnv(
    val book: HealthBook,
    val clock: () -> Long,
    val zone: ZoneId,
) {
    fun fmt(ms: Long): String = DAY_HM.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** "2026-12-03" (noon that day) or "2026-12-03T08:30"; blank = now. */
    fun at(s: String?): Result<Long> {
        val t = s?.trim().orEmpty()
        if (t.isEmpty()) return Result.success(clock())
        runCatching { LocalDateTime.parse(t) }.getOrNull()?.let { return Result.success(it.atZone(zone).toInstant().toEpochMilli()) }
        runCatching { LocalDate.parse(t) }.getOrNull()?.let { return Result.success(it.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()) }
        return Result.failure(IllegalArgumentException("date must look like 2026-12-03 or 2026-12-03T08:30"))
    }
}

private class NoteAddTool(
    private val env: NoteEnv,
) : SimpleTool(
        "health_note_add",
        GROUP,
        Risk.WRITE,
        "Save something for the user's health file: a complaint (symptom they feel, e.g. \"baş ağrısı\"), a report " +
            "(MR, X-ray, a doctor's written report: its summary as the user gives it) or a doctor note (what a doctor said " +
            "at a visit) or a question (something to ask the doctor next time; it goes on the doctor page). Write the user's " +
            "words; never add a diagnosis or interpretation.",
        {
            string("type", "complaint, report, doctor_note or question", required = true, enum = FILE_TYPES.map { it.key })
            string("title", "Short title, e.g. \"Baş ağrısı\", \"Beyin MR\", \"Kardiyoloji kontrol\"", required = true)
            string("body", "Details in the user's words")
            string("date", "When: \"2026-12-03\" or \"2026-12-03T08:30\"; default now")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val type = EntryType.byKey(args.reqStr("type"))?.takeIf { it in FILE_TYPES } ?: return ToolResult("type must be complaint, report, doctor_note or question", Effect.FAILED)
        val title = args.reqStr("title").trim().ifEmpty { return ToolResult("title is empty", Effect.FAILED) }
        val at = env.at(args.str("date")).getOrElse { return ToolResult("Not saved: ${it.message}", Effect.FAILED) }
        val id = env.book.saveEntry(HealthEntry(type = type, at = at, title = title, body = args.str("body")?.trim()?.takeIf { it.isNotEmpty() }))
        return ToolResult("Saved ${type.key} #$id \"$title\" · ${env.fmt(at)}", Effect.CHANGED)
    }
}

private class StressTool(
    private val env: NoteEnv,
) : SimpleTool(
        "health_stress",
        GROUP,
        Risk.WRITE,
        "Record the user's stress as they rate it, 1 (calm) to 10 (worst), with what triggered it. Only a number the " +
            "user gives; never guess it from their messages.",
        {
            integer("score", "1-10 as the user said", required = true)
            string("triggers", "Comma-separated, e.g. \"iş, uyku\"")
            string("note", "A few words in the user's words")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val score = args.int("score")?.takeIf { it in 1..10 } ?: return ToolResult("score must be 1-10", Effect.FAILED)
        val tags = args.str("triggers").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(8)
        val now = env.clock()
        env.book.saveEntry(HealthEntry(type = EntryType.STRESS, at = now, title = args.str("note")?.trim().orEmpty(), score = score, tags = tags))
        return ToolResult("Recorded stress $score/10" + (if (tags.isEmpty()) "" else " (${tags.joinToString()})") + " · ${env.fmt(now)}", Effect.CHANGED)
    }
}

private class NotesTool(
    private val env: NoteEnv,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_notes",
        GROUP,
        Risk.READ,
        "The user's health file entries, newest first: complaints, reports, doctor notes, questions and stress ratings. Their own " +
            "words; repeat them, never interpret them.",
        {
            string("type", "Only this kind", enum = EntryType.KEYS)
            integer("days", "How far back; default 90")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val type = args.str("type")?.takeIf { it.isNotBlank() }?.let { EntryType.byKey(it) ?: return ToolResult("unknown type $it", Effect.FAILED) }
        if (HealthShare.closed(modelMayRead)) return ToolResult(HealthShare.KEPT, Effect.FAILED)
        val days = (args.int("days") ?: 90).coerceIn(1, 3650)
        val now = env.clock()
        val list = env.book.entries(type, now - days * 86_400_000L, now + 60_000L)
        if (list.isEmpty()) return ToolResult(untrusted("health", "No entries in the last $days days."), Effect.NO_CHANGE)
        val lines =
            list.map { e ->
                buildString {
                    append("#${e.id} ${env.fmt(e.at)} ${e.type.key}")
                    e.score?.let { append(" $it/10") }
                    if (e.title.isNotEmpty()) append(" · ${e.title}")
                    if (e.tags.isNotEmpty()) append(" · ${e.tags.joinToString()}")
                    e.body?.let { append(" — $it") }
                    e.endedAt?.let { append(" · ended ${env.fmt(it)}") }
                }
            }
        return ToolResult(untrusted("health", lines.joinToString("\n")), Effect.NO_CHANGE)
    }
}

private class NoteEndTool(
    private val env: NoteEnv,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_note_end",
        GROUP,
        Risk.WRITE,
        "A complaint is over (the user says it passed): it gets an end time and stays in the file.",
        { integer("id", "The complaint's id from health_notes", required = true) },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val e = args.int("id")?.let { env.book.entry(it.toLong()) } ?: return ToolResult("no entry with that id; call health_notes", Effect.FAILED)
        if (e.type != EntryType.COMPLAINT) return ToolResult("only a complaint can end; #${e.id} is a ${e.type.key}", Effect.FAILED)
        val now = env.clock()
        env.book.saveEntry(e.copy(endedAt = now))
        val title = if (HealthShare.closed(modelMayRead)) "" else " \"${e.title}\""
        return ToolResult("Complaint #${e.id}$title ended · ${env.fmt(now)}", Effect.CHANGED)
    }
}

private class NoteDeleteTool(
    private val env: NoteEnv,
    private val title: () -> String,
) : SimpleTool(
        "health_note_delete",
        GROUP,
        Risk.SENSITIVE,
        "Delete one health file entry. Always asks the user.",
        { integer("id", "The entry's id from health_notes", required = true) },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val e = args.int("id")?.let { env.book.entry(it.toLong()) } ?: return ToolResult("no entry with that id; call health_notes", Effect.FAILED)
        if (!ctx.requestApproval(title(), "${e.type.key} · ${e.title.ifEmpty { env.fmt(e.at) }}")) return ToolResult("The user kept #${e.id}.", Effect.NEEDS_USER)
        env.book.deleteEntry(e.id)
        return ToolResult("Deleted #${e.id}.", Effect.CHANGED)
    }
}
