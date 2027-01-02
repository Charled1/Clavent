package dev.clavent.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyKey
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.AgentTrend
import dev.clavent.mcp.ModelTurns
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How the agent's real work went, by one yardstick for every model (ADR-0084); re-read when the page refreshes. */
@Composable
internal fun AgentPerformanceSection(
    app: ClaventApp,
    refresh: Int,
) {
    val report by produceState<AgentReport?>(null, refresh) {
        value = withContext(Dispatchers.IO) { AgentReport.of(app.agentPerformance.work(), System.currentTimeMillis()) }
    }
    report?.let { AgentPerformanceBlock(it) }
    val specialists by produceState<List<dev.clavent.mcp.AgentPerformanceStore.Specialist>>(emptyList(), refresh) {
        value = withContext(Dispatchers.IO) { app.agentPerformance.specialists() }
    }
    if (specialists.isNotEmpty()) {
        MoneySection(stringResource(R.string.specialist_results)) {
            specialists.forEach { row ->
                val note = if (row.limited) stringResource(R.string.specialist_limited) else ""
                MoneyText("${row.id} / ${row.area}  ${row.verified}/${row.observations} $note")
            }
        }
    }
}

/** The work of the last thirty days as one bar and what it says; how each model did is on the Model page. */
@Composable
internal fun AgentPerformanceBlock(report: AgentReport) {
    MoneySection(stringResource(R.string.agent_perf_title)) {
        if (report.total == 0) {
            MoneyText(stringResource(R.string.agent_perf_empty))
            return@MoneySection
        }
        MoneyText(pluralStringResource(R.plurals.agent_perf_headline, report.total, report.total, report.ok, AgentReport.DAYS))
        WorkBar(report)
        val lines =
            listOfNotNull(
                stringResource(R.string.agent_perf_trend) to trendText(report.trend),
                stringResource(R.string.agent_perf_trouble) to troubleText(report),
                report.wastedPerHundred?.let { stringResource(R.string.agent_perf_wasted) to stringResource(R.string.agent_perf_wasted_value, it) },
                stringResource(R.string.agent_perf_time) to timeText(report),
                report.turns?.let { stringResource(R.string.agent_perf_turns) to turnsText(it) },
                report.reasons.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.agent_perf_reasons) to reasonsText(it) },
            )
        lines.forEachIndexed { i, (title, text) -> MoneyLine(title, text, last = i == lines.lastIndex) }
        if (report.user > 0) MoneyNote(pluralStringResource(R.plurals.agent_perf_user, report.user, report.user))
        MoneyNote(stringResource(R.string.agent_perf_note))
    }
}

/** Finished, not sure and not finished: the same colours as on the Model page. */
@Composable
private fun WorkBar(report: AgentReport) {
    val c = Cp.colors
    val parts =
        listOf(
            Triple(c.success, R.string.agent_perf_ok, report.ok),
            Triple(c.labelTertiary, R.string.agent_perf_doubt, report.doubt),
            Triple(c.warn, R.string.agent_perf_failed, report.failed),
        )
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(14.dp)) {
        val gap = 2.dp.toPx()
        var x = 0f
        parts.filter { it.third > 0 }.forEach { (color, _, count) ->
            val width = axis(count, report.total, size.width)
            drawRoundRect(color, Offset(x, 0f), Size((width - gap).coerceAtLeast(gap), size.height), CornerRadius(3.dp.toPx()))
            x += width
        }
    }
    Column(Modifier.padding(bottom = Space.sm)) {
        MoneyKey(parts.map { (color, label, count) -> color to stringResource(R.string.agent_perf_count, stringResource(label), count) })
    }
}

@Composable
private fun trendText(trend: AgentTrend): String =
    when (trend) {
        AgentTrend.TooLittle -> stringResource(R.string.agent_perf_trend_little)
        AgentTrend.Same -> stringResource(R.string.agent_perf_trend_same)
        is AgentTrend.Changed ->
            if (trend.points > 0) {
                stringResource(R.string.agent_perf_trend_up, trend.points)
            } else {
                stringResource(R.string.agent_perf_trend_down, -trend.points)
            }
    }

@Composable
private fun troubleText(report: AgentReport): String =
    if (report.troubled == 0) {
        stringResource(R.string.agent_perf_trouble_none)
    } else {
        pluralStringResource(R.plurals.agent_perf_trouble_value, report.troubled, report.troubled, report.recovered)
    }

@Composable
private fun timeText(report: AgentReport): String {
    val typical = report.medianMs?.let { durationText(it) } ?: return stringResource(R.string.perf_no_data)
    val split = with(report.time) { stringResource(R.string.agent_perf_time_split, think, tools, user, app) }
    return stringResource(R.string.agent_perf_time_value, typical) + "\n" + split
}

@Composable
private fun turnsText(turns: ModelTurns): String =
    listOfNotNull(
        pluralStringResource(R.plurals.agent_perf_turns_value, turns.perWork, turns.perWork, durationText(turns.ms)),
        turns.written.takeIf { it > 0 }?.let { stringResource(R.string.agent_perf_turns_written, it.toInt()) },
        turns.cachedPercent?.let { stringResource(R.string.agent_perf_turns_cached, it) },
    ).joinToString("\n")

@Composable
internal fun durationText(ms: Long): String {
    val length = ms.milliseconds.coerceAtLeast(1.seconds)
    return length.toComponents { minutes, seconds, _ ->
        if (minutes == 0L) {
            stringResource(R.string.agent_perf_seconds, seconds)
        } else {
            stringResource(R.string.agent_perf_minutes, minutes.toInt(), seconds)
        }
    }
}

@Composable
private fun reasonsText(reasons: List<Pair<String, Int>>): String =
    reasons
        .map { (why, count) -> stringResource(R.string.agent_perf_count, stringResource(reasonLabel(why)), count) }
        .joinToString("\n")

@StringRes
private fun reasonLabel(why: String): Int =
    when (why) {
        "gave_up" -> R.string.agent_perf_reason_gave_up
        "unfinished" -> R.string.agent_perf_reason_unfinished
        "loop" -> R.string.agent_perf_reason_loop
        "limit" -> R.string.agent_perf_reason_limit
        "error" -> R.string.agent_perf_reason_error
        "cut" -> R.string.agent_perf_reason_cut
        else -> R.string.agent_perf_reason_other
    }
