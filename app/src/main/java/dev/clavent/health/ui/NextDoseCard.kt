package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.health.DoseKey
import dev.clavent.health.DoseStatus
import dev.clavent.health.Med
import dev.clavent.health.MedReminders
import dev.clavent.health.MedSchedule
import dev.clavent.health.rhythm
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private class Next(
    val med: Med,
    val key: DoseKey,
    val open: Boolean,
)

/** Today's first open dose (Aldım / Atla right here), else the next one; nothing when no medicine is recorded. */
@Composable
fun NextDoseCard(
    app: ClaventApp,
    zone: ZoneId,
) {
    val book = app.healthBook
    val scope = rememberCoroutineScope()
    val tick by book.changes().collectAsState(0L)
    val next by produceState<Next?>(null, tick) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    val meds = book.meds()
                    val logs = book.doses(now - MedSchedule.MISSED_AFTER_MS - 86_400_000L, now + 86_400_000L)
                    val open = MedReminders.showing(meds, logs, app.healthDesk.medicines.snoozes(), now, zone).firstOrNull()
                    if (open != null) {
                        meds.firstOrNull { it.id == open.medId }?.let { Next(it, open, true) }
                    } else {
                        MedSchedule.next(meds, now + 1, zone)?.let { (m, due) -> Next(m, DoseKey(m.id, due), false) }
                    }
                }.getOrNull()
            }
    }
    val n = next ?: return
    val time = DateTimeFormatter.ofPattern(if (n.open) "HH:mm" else "dd.MM HH:mm").format(Instant.ofEpochMilli(n.key.dueAt).atZone(zone))
    Column(
        Modifier.fillMaxWidth().clip(Radius.lg).background(if (n.open) Cp.colors.warnSoft else Cp.colors.bgLayer1).padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(stringResource(R.string.health_next_dose), style = MaterialTheme.typography.labelMedium, color = if (n.open) Cp.colors.onWarnSoft else Cp.colors.labelTertiary)
        Text("${n.med.name} ${n.med.dose}", fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
        Text(
            if (n.open) stringResource(R.string.health_dose_due_now, time) else stringResource(R.string.health_dose_at, time, n.med.note ?: rhythm(LocalContext.current, n.med.frequency)),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        if (n.open) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(
                    stringResource(R.string.health_med_skip),
                    { scope.launch(Dispatchers.IO) { app.healthDesk.medicines.answer(n.key, DoseStatus.SKIPPED) } },
                    Modifier.weight(1f),
                    primary = false,
                )
                CpButton(stringResource(R.string.health_med_taken), { scope.launch(Dispatchers.IO) { app.healthDesk.medicines.answer(n.key, DoseStatus.TAKEN) } }, Modifier.weight(1f))
            }
        }
    }
}
