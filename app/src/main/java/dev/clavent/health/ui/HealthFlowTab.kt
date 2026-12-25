package dev.clavent.health.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.health.DoseState
import dev.clavent.health.DoseStatus
import dev.clavent.health.EntryType
import dev.clavent.health.FlowItem
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthFormat
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.emptyState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.loadingBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun FlowTab(
    days: List<MetricDay>,
    book: HealthBook,
    zone: ZoneId,
) {
    var tick by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<UiState<List<FlowItem>>>(UiState.Loading) }
    LaunchedEffect(days, tick) {
        items = UiState.Loading
        val to = System.currentTimeMillis()
        val from = to - 7 * 86_400_000L
        items =
            withContext(Dispatchers.IO) {
                flowState(
                    runCatching {
                        FlowItem.merge(days.flatMap { it.week }, book.doses(from, to), book.meds(), book.entries(null, from, to))
                    },
                )
            }
    }
    when (val s = items) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> emptyState(stringResource(R.string.health_flow_empty))
        is UiState.Error ->
            errorState(
                stringResource(R.string.health_load_failed),
                { tick++ },
                stringResource(R.string.health_retry),
            )
        is UiState.Content -> flowContent(s.value, zone)
    }
}

/** The merged timeline itself; [FlowTab] owns its Loading/Empty/Error states. */
@Composable
private fun flowContent(
    all: List<FlowItem>,
    zone: ZoneId,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dayFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMMM EEEE", locale) }
    all.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }.forEach { (date, rows) ->
        Group(dayFmt.format(date)) {
            rows.forEach {
                when (it) {
                    is FlowItem.Reading -> FlowRow(it.m, zone)
                    is FlowItem.Dose ->
                        FlowLine(
                            it.med.name + " · " + it.med.dose,
                            doseLabel(if (it.log.status == DoseStatus.TAKEN) DoseState.TAKEN else DoseState.SKIPPED),
                            it.at,
                            zone,
                        )
                    is FlowItem.Entry ->
                        if (it.e.type == EntryType.STRESS) {
                            FlowLine(
                                stringResource(R.string.health_stress_score, it.e.score ?: 0),
                                (it.e.tags + it.e.title).filter(
                                    String::isNotBlank,
                                ).joinToString(", ").ifEmpty { stringResource(entryKindRes(it.e.type)) },
                                it.at,
                                zone,
                            )
                        } else {
                            FlowLine(it.e.title, stringResource(entryKindRes(it.e.type)), it.at, zone)
                        }
                }
            }
        }
    }
}

/** The kind an Akış row names under its title (every type its own; no fallback that mislabels a new one). */
internal fun entryKindRes(t: EntryType) =
    when (t) {
        EntryType.COMPLAINT -> R.string.health_folder_complaints
        EntryType.REPORT -> R.string.health_folder_reports
        EntryType.DOCTOR_NOTE -> R.string.health_folder_notes
        EntryType.QUESTION -> R.string.health_folder_questions
        EntryType.STRESS -> R.string.health_stress_title
    }

@Composable
private fun FlowLine(
    title: String,
    detail: String,
    at: Long,
    zone: ZoneId,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Cp.colors.labelPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
        Text(time(at, zone), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun FlowRow(
    m: Measurement,
    zone: ZoneId,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(HEALTH_METRIC_LABELS.getValue(m.metric)) + " · " +
                    HealthFormat.value(m.metric, m.reading) + " " + unitLabel(m.metric),
                color = Cp.colors.labelPrimary,
            )
            Text(
                sourceLabel(m.source, m.metric) + (m.note?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        Text(time(m.takenAt, zone), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}
