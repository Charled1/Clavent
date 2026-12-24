package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate

/** The daily performance report (ADR-0095) for the agent: the same stored numbers the Vadeli report page shows. */
internal class FuturesDailyReportTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_daily_report"
    override val description =
        """
        The performance report of one Istanbul trading day of the current account, written by the app after midnight from
        stored trades. Without day it returns the newest finished one; day takes an ISO date (2026-12-19) or "today" for
        the running day, which is not final. days lists the stored dates.
        sections keeps REAL (demo=true: Binance demo money), PAPER and EXPERIMENT apart: never add them up. net is after
        costs. costs are signed USDT: commission and funding were recorded by Binance, commissionEstimated and
        fundingEstimated are the app's estimates, and the ...Missing counts are trades without a record. Say so; null is
        unknown, not zero. unknown counts closed trades without a confirmed result.
        findings: what went wrong (LOSS_OVER_PLAN, WORSE_ENTRY, STOP_UNVERIFIED, PLAN_STEP_REFUSED, ORDER_FAILED, LOSS_LIMIT) and
        candidates for trades not worth taking (QUICK_REENTRY within an hour of a loss, COSTS_ATE_GAIN, WARNED_LOSS).
        weakening compares the newest 10 trades with the 10 before. missed counts declined ideas whose virtual trade
        ended that day. hypothesis is the claim the next 5 trades test, check the verdict on the one before: five trades
        are a hint, not proof, so never change a rule from one report. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("day")
    override val inputSchema = schema(emptyList()) { str("day") }

    override suspend fun run(args: JsonObject): ToolResult {
        val asked = args.text("day")?.trim()?.takeIf { it.isNotEmpty() }
        val today = TradingDay.dayOf(f.clock())
        val day =
            when {
                asked == null -> null
                asked.equals("today", ignoreCase = true) -> today
                else ->
                    runCatching { LocalDate.parse(asked) }
                        .getOrElse { throw ToolArgumentException("day must be an ISO date or today") }
            }
        val stored = f.dailyReports.all()
        val report =
            when (day) {
                null -> stored.firstOrNull()
                today -> f.dailyReports.today()
                else -> stored.firstOrNull { it.date == day }
            }
        val payload =
            buildJsonObject {
                put("final", report != null && report.date < today)
                if (report == null) {
                    val which = day ?: "any finished day"
                    put("note", "No report for $which: nothing happened on it, or it is older than the reports")
                } else {
                    put("report", DailyReports.json.encodeToJsonElement(report))
                }
                putJsonArray("days") { stored.take(DAYS).forEach { add(JsonPrimitive(it.day)) } }
            }
        return ToolResult(untrusted("futures-daily-report", payload.toString()), Effect.NO_CHANGE)
    }

    private companion object {
        const val DAYS = 30
    }
}
