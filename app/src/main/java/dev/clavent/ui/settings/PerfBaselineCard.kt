package dev.clavent.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.perf.MemorySnapshot
import dev.clavent.perf.PerfMath
import dev.clavent.perf.ToolLatencyStat
import dev.clavent.perf.readMemorySnapshot
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What was measured on this phone; a value not measured yet is null. */
internal data class PerfBaseline(
    val coldMedianMs: Long?,
    val coldLastMs: Long?,
    val memory: MemorySnapshot,
    val drainPerHour: Double?,
    val night: PerfMath.NightDrain?,
    val idleNight: PerfMath.NightDrain?,
    val slowestTools: List<ToolLatencyStat>,
)

/**
 * ADR-0070 measurement on Diagnostics: cold-start median and last value, app and engine PSS,
 * the unplugged battery drain of the last 24 h and the slowest tools by p95 — all from the local
 * baseline store (`perf-baseline.json`) plus a memory snapshot taken as this screen opens.
 */
@Composable
internal fun PerfBaselineBlock(base: PerfBaseline) {
    val none = stringResource(R.string.perf_no_data)
    val opening = base.coldMedianMs?.let { stringResource(R.string.diag_perf_opening, it) }
    val memory = base.memory.appPssMb?.let { stringResource(R.string.diag_perf_memory, it) }
    DiagFold(stringResource(R.string.perf_title), listOfNotNull(opening, memory).joinToString(" ").ifEmpty { none }) {
        MoneyLine(stringResource(R.string.perf_cold_median), amount = base.coldMedianMs?.let { stringResource(R.string.perf_ms_value, it) } ?: none)
        MoneyLine(stringResource(R.string.perf_cold_last), amount = base.coldLastMs?.let { stringResource(R.string.perf_ms_value, it) } ?: none)
        MoneyLine(stringResource(R.string.perf_memory_app), amount = base.memory.appPssMb?.let { stringResource(R.string.perf_mb_value, it) } ?: none)
        MoneyLine(stringResource(R.string.perf_memory_engine), amount = base.memory.enginePssMb?.let { stringResource(R.string.perf_mb_value, it) } ?: none)
        MoneyLine(stringResource(R.string.perf_drain), amount = base.drainPerHour?.let { stringResource(R.string.perf_drain_value, it) } ?: none)
        MoneyLine(stringResource(R.string.field_night), amount = nightText(base.night) ?: none)
        MoneyLine(stringResource(R.string.field_night_idle), amount = nightText(base.idleNight) ?: none, last = true)
        Text(
            stringResource(R.string.perf_slowest_tools),
            Modifier.padding(top = Space.lg),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelSecondary,
        )
        if (base.slowestTools.isEmpty()) MoneyNote(none)
        base.slowestTools.forEachIndexed { i, stat ->
            MoneyLine(stat.tool, stringResource(R.string.perf_tool_value, stat.p50Ms, stat.p95Ms), last = i == base.slowestTools.lastIndex)
        }
    }
}

@Composable
private fun nightText(night: PerfMath.NightDrain?): String? = night?.let { stringResource(R.string.field_night_result, it.drop, it.minutes) }

/** ADR-0070: the baseline, measured again when the page refreshes and never on the main thread. */
@Composable
internal fun PerfBaselineSection(
    app: ClaventApp,
    refresh: Int,
) {
    val base by produceState<PerfBaseline?>(null, refresh) {
        value =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val localNow = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
                val snapshot = app.perf.snapshot()
                PerfBaseline(
                    coldMedianMs = PerfMath.median(snapshot.coldStarts.map { it.durationMs }),
                    coldLastMs = snapshot.coldStarts.lastOrNull()?.durationMs,
                    memory = readMemorySnapshot(app),
                    drainPerHour = PerfMath.drainPercentPerHour(snapshot.battery, now),
                    night = PerfMath.nightDrain(snapshot.battery, localNow),
                    idleNight = PerfMath.nightDrain(snapshot.battery, localNow, screenOffOnly = true),
                    slowestTools = PerfMath.slowestTools(snapshot.toolCalls),
                )
            }
    }
    base?.let { PerfBaselineBlock(it) }
}
