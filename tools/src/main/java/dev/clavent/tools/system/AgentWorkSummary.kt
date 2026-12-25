package dev.clavent.tools.system

import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.AgentTrend
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

/** The Diagnostics page's "Agent performance" card for the agent itself (ADR-0084); null before there is any work. */
internal fun agentWorkJson(report: AgentReport): JsonObject? =
    if (report.total == 0) {
        null
    } else {
        buildJsonObject {
            put("days", AgentReport.DAYS)
            put("jobs", report.total)
            put("finished_cleanly", report.ok)
            put("not_confirmed", report.doubt)
            put("not_finished", report.failed)
            put("ended_by_user_not_counted", report.user)
            putJsonObject("why_not_finished") { report.reasons.forEach { (why, count) -> put(why, count) } }
            put("jobs_with_a_failed_step", report.troubled)
            put("of_those_finished_cleanly", report.recovered)
            report.wastedPerHundred?.let { put("wasted_calls_per_100", it) }
            report.medianMs?.let { put("median_seconds", it / MS) }
            report.turns?.let { turns ->
                put("median_model_turns", turns.perWork)
                put("seconds_per_model_turn", turns.ms / MS)
                put("tokens_written_per_model_turn", turns.written)
                turns.cachedPercent?.let { put("input_from_cache_percent", it) }
            }
            putJsonArray("models") {
                report.models.forEach { row ->
                    addJsonObject {
                        put("model", "${row.provider}/${row.model}")
                        put("jobs", row.total)
                        put("finished_cleanly_percent", row.okPercent)
                        row.medianMs?.let { put("median_seconds", it / MS) }
                    }
                }
            }
            put("last_7_days_vs_4_weeks_before", trendText(report.trend))
        }
    }

private const val MS = 1000

private fun trendText(trend: AgentTrend): String =
    when (trend) {
        AgentTrend.TooLittle -> "too little work to compare"
        AgentTrend.Same -> "no clear difference with the same models"
        is AgentTrend.Changed -> "%+d finished jobs of 100 with the same models".format(Locale.ROOT, trend.points)
    }
