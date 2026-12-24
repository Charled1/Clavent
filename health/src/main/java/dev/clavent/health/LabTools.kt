package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * ADR-0045 slice 3: lab sheets. Clavent only makes a draft; the user checks every row on Health › Dosya › Tahliller and
 * confirms, and only then do the values become results (user decision).
 */
fun labTools(
    book: HealthBook,
    /** The OCR text of the sheet at a path (rows joined), or a failure whose message says why it was not read. */
    read: suspend (String) -> Result<String>,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    modelMayRead: () -> Boolean,
): List<PhoneTool> {
    val env = NoteEnv(book, clock, zone)
    return listOf(LabDraftTool(env, read), LabsTool(env, modelMayRead))
}

private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private class LabDraftTool(
    private val env: NoteEnv,
    private val read: suspend (String) -> Result<String>,
) : SimpleTool(
        "health_lab_draft",
        "health",
        Risk.WRITE,
        "Read a lab result sheet (a photo, screenshot or PDF the user attached, or one in shared storage such as " +
            "/sdcard/Download/tahlil.pdf; the first ${LabInput.MAX_PDF_PAGES} PDF pages) into a draft table. Nothing is saved as a " +
            "result: the user checks each row on the Health screen (Dosya › Tahliller) and confirms. Tell them so. Never " +
            "interpret the values.",
        {
            string("path", "Chat upload path, or a shared storage path like /sdcard/Download/tahlil.pdf", required = true)
            string("date", "The day the sample was taken, \"2026-11-12\"; default today")
            string("source", "Lab or hospital name as written on the sheet")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val text = read(args.reqStr("path")).getOrElse { return ToolResult(it.message ?: "Could not read that file.", Effect.FAILED) }
        val rows = LabParse.rows(text)
        if (rows.isEmpty()) return ToolResult("No lab rows found in that file; ask the user for a sharper photo of the table.", Effect.FAILED)
        val takenAt = env.at(args.str("date")).getOrElse { return ToolResult("Not read: ${it.message}", Effect.FAILED) }
        val id =
            env.book.saveDraft(
                LabDraft(createdAt = env.clock(), source = args.str("source")?.trim().orEmpty(), takenAt = takenAt, rows = rows),
            )
        val unsure = rows.count { it.unsure }
        return ToolResult(
            "Draft #$id: ${rows.size} rows ($unsure unsure) for ${DAY.format(Instant.ofEpochMilli(takenAt).atZone(env.zone))}. " +
                "Nothing is saved yet: the user checks and confirms them on Health › Dosya › Tahliller.",
            Effect.CHANGED,
        )
    }
}

private class LabsTool(
    private val env: NoteEnv,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_labs",
        "health",
        Risk.READ,
        "The user's confirmed lab results, oldest first, with the lab's own reference range and whether the value is " +
            "below, inside or above it. Numbers only; never interpret or diagnose.",
        { string("test", "Only tests whose name contains this, e.g. \"glukoz\"") },
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (HealthShare.closed(modelMayRead)) return ToolResult(HealthShare.KEPT, Effect.FAILED)
        val q = args.str("test")?.trim()?.lowercase().orEmpty()
        val labs = env.book.labs().filter { q.isEmpty() || q in it.test.lowercase() }
        if (labs.isEmpty()) return ToolResult(untrusted("health", "No confirmed lab results" + (if (q.isEmpty()) "." else " for \"$q\".")), Effect.NO_CHANGE)
        val lines =
            labs.map { l ->
                val side =
                    when (l.side()) {
                        -1 -> ", below"
                        1 -> ", above"
                        0 -> ", inside"
                        else -> ""
                    }
                val ref = if (l.rangeText.isEmpty()) "" else " (ref ${l.rangeText}$side)"
                "${DAY.format(Instant.ofEpochMilli(l.takenAt).atZone(env.zone))} ${l.test} ${l.valueText}" + (if (l.unit.isEmpty()) "" else " ${l.unit}") + ref +
                    (if (l.source.isEmpty()) "" else " · ${l.source}")
            }
        return ToolResult(untrusted("health", lines.joinToString("\n")), Effect.NO_CHANGE)
    }
}
