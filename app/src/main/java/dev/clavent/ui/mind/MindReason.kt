package dev.clavent.ui.mind

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.proactive.R
import dev.clavent.signal.DayPart
import dev.clavent.signal.Days
import dev.clavent.signal.Evidence
import dev.clavent.signal.Finding
import dev.clavent.signal.MindMemory
import dev.clavent.signal.Side
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import java.time.LocalDate

private const val RECENT_DAYS = 14L
private const val FIRST_RECORDS = 4

/** "Neden?": the days, the four sides of the choice, the records behind it and what would be asked of the agent. */
@Composable
internal fun MindReason(
    f: Finding,
    memory: MindMemory,
    look: MindLook,
    onUse: (Finding, String) -> Unit,
    onPass: (Finding) -> Unit,
) {
    val s = look.saying(f, memory)
    val day = memory.view?.day ?: return
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.page, end = Space.page, top = Space.xs, bottom = Space.xxl),
    ) {
        item(key = "said") {
            Text(s.title, style = MaterialTheme.typography.headlineMedium, color = Cp.colors.labelPrimary)
            if (s.why.isNotBlank()) Column(Modifier.padding(top = Space.sm)) { Body(s.why) }
        }
        if (f.values.isNotEmpty()) {
            item(key = "days") {
                Section(stringResource(R.string.mind_reason_days, f.name), stringResource(R.string.mind_reason_band)) {
                    DayBars(f.values, f.normalLow, f.normalHigh, changedDays(f, day), look)
                }
            }
        }
        item(key = "chosen") {
            Section(stringResource(R.string.mind_reason_chosen), null) {
                Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                    look.words.sides(f).forEach { SideRow(it, look) }
                }
                Note(stringResource(if (s.byModel) R.string.mind_reason_model else R.string.mind_reason_phone))
            }
        }
        if (f.evidence.isNotEmpty()) item(key = "records") { Records(f, look) }
        item(key = "if") {
            Section(stringResource(R.string.mind_reason_if), stringResource(R.string.mind_reason_if_body)) {
                Text(
                    look.show(s.request),
                    Modifier.fillMaxWidth().clip(Radius.lg).panelFill().panelLine(Radius.lg).padding(Space.lg),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelPrimary,
                )
                Row(Modifier.padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    CpButton(s.action, { onUse(f, s.request) })
                    TextButton(onClick = { onPass(f) }) {
                        Text(stringResource(R.string.proactive_skip), color = Cp.colors.labelTertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SideRow(
    side: Side,
    look: MindLook,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            side.label,
            Modifier.width(96.dp).padding(end = Space.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelPrimary,
        )
        Column(Modifier.weight(1f).padding(top = 7.dp)) {
            SideBar(side.value)
            Text(
                look.show(side.text),
                Modifier.padding(top = Space.xs),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun Records(
    f: Finding,
    look: MindLook,
) {
    var all by rememberSaveable(f.id) { mutableStateOf(false) }
    val shown = if (all) f.evidence else f.evidence.take(FIRST_RECORDS)
    Section(stringResource(R.string.mind_reason_records), null) {
        shown.forEach { e -> RecordLine(e, f, look) }
        val rest = f.evidence.size - shown.size
        if (rest > 0) {
            Line(stringResource(R.string.mind_reason_more, rest), null, { all = true }) {
                Text(
                    stringResource(R.string.mind_reason_show),
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.accentText,
                )
            }
        }
    }
}

@Composable
private fun RecordLine(
    e: Evidence,
    f: Finding,
    look: MindLook,
) {
    val day = look.words.day(e.day)
    Line(e.title.ifBlank { day }, if (e.title.isBlank()) null else day, null) {
        val side = e.value?.let { look.amount(it, f.measure) } ?: e.time
        if (side != null) {
            Text(
                side,
                Modifier.padding(start = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelPrimary,
            )
        }
    }
}

/** The days the change was seen on: the last two weeks, or only their weekends or workdays. */
internal fun changedDays(
    f: Finding,
    today: LocalDate,
): Set<LocalDate> =
    f.values.map { it.day }.filter { d ->
        d >= today.minusDays(RECENT_DAYS) &&
            when (f.part) {
                DayPart.ALL -> true
                DayPart.WEEKEND -> Days.weekend(d)
                DayPart.WORKDAY -> !Days.weekend(d)
            }
    }.toSet()
