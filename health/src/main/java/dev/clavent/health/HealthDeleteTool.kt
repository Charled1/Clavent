package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import java.time.LocalDate
import java.time.ZoneId

/**
 * User 2026-12-06: test readings could not be removed. Deletes readings or lab rows by metric, day range and source,
 * always after the user's yes with the count shown. Values never reach the logs (rule 6).
 */
fun healthDeleteTool(
    repo: HealthRepo,
    book: HealthBook,
    zone: ZoneId = ZoneId.systemDefault(),
    approvalTitle: () -> String,
): PhoneTool = HealthDeleteTool(repo, book, zone, approvalTitle)

private class HealthDeleteTool(
    private val repo: HealthRepo,
    private val book: HealthBook,
    private val zone: ZoneId,
    private val approvalTitle: () -> String,
) : SimpleTool(
        "health_delete",
        "health",
        Risk.WRITE,
        "Delete the user's health data, e.g. test readings. what: \"readings\" (measurements) or \"labs\" (lab results). " +
            "Narrow it with metric (readings only), from/to days \"2026-12-05\" (inclusive) and source (e.g. \"test\"). " +
            "The user sees how many rows will go and must say yes; nothing is deleted otherwise. Use health_query first " +
            "to see what is there. Notes are deleted with health_note_delete.",
        {
            string("what", "\"readings\" or \"labs\"", required = true, enum = listOf("readings", "labs"))
            string("metric", "Only this measurement (readings)", enum = HealthMetric.KEYS)
            string("from", "First day, \"2026-12-05\"; default the beginning")
            string("to", "Last day, \"2026-12-06\"; default today")
            string("source", "Only rows from this source, e.g. \"test\" (case ignored)")
        },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val bad = listOf("from", "to").firstOrNull { k -> args.str(k)?.isNotBlank() == true && day(args.str(k)) == null }
        if (bad != null) return ToolResult("Nothing deleted: $bad must look like 2026-12-05.", Effect.FAILED)
        val from = day(args.str("from"))?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: 0L
        val to = day(args.str("to"))?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1) ?: Long.MAX_VALUE
        if (from > to) return ToolResult("Nothing deleted: from is after to.", Effect.FAILED)
        val source = args.str("source")?.trim()?.takeIf { it.isNotEmpty() }
        val fromSource = { s: String -> source == null || s.equals(source, ignoreCase = true) }
        val labs = args.reqStr("what") == "labs"
        val metric = args.str("metric")?.takeIf { it.isNotBlank() }?.let { HealthMetric.byKey(it) ?: return ToolResult("unknown metric \"$it\"", Effect.FAILED) }
        val (ids, label) =
            if (labs) {
                book.labs().filter { it.takenAt in from..to && fromSource(it.source) }.map { it.id } to "lab results"
            } else {
                val metrics = metric?.let { listOf(it) } ?: HealthMetric.entries
                metrics.flatMap { m -> repo.between(m, from, to).filter { fromSource(it.source) }.map { it.id } } to
                    (metric?.key?.let { "$it readings" } ?: "readings")
            }
        val scope = listOfNotNull(source?.let { "source $it" }, args.str("from")?.let { "from $it" }, args.str("to")?.let { "to $it" }).joinToString(", ")
        val what = "${ids.size} $label" + if (scope.isEmpty()) "" else " ($scope)"
        if (ids.isEmpty()) return ToolResult("Nothing to delete: no $label match.", Effect.NO_CHANGE)
        if (!ctx.requestApproval(approvalTitle(), what)) return ToolResult("The user kept them: $what.", Effect.NEEDS_USER)
        if (labs) book.deleteLabs(ids) else repo.delete(ids)
        return ToolResult("Deleted $what.", Effect.CHANGED)
    }

    private fun day(s: String?): LocalDate? = s?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
