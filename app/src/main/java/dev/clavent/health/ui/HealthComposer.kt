package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.health.DoseKey
import dev.clavent.health.DoseStatus
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthParse
import dev.clavent.health.HealthToday
import dev.clavent.health.Measurement
import dev.clavent.health.MedSchedule
import dev.clavent.health.QuickEntry
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.pageGround
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * The Health composer (mockup round 2): "şeker 104", "2 bardak su", "D3'ü aldım" are saved on the phone; anything else
 * goes to Clavent in the chat via [onAsk].
 */
@Composable
fun HealthComposer(
    app: ClaventApp,
    zone: ZoneId,
    onAsk: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    fun submit() {
        val t = text.trim()
        if (t.isEmpty()) return
        val entry = QuickEntry.parse(t)
        if (entry == null) {
            text = ""
            result = null
            onAsk(t)
            return
        }
        scope.launch {
            val outcome: Pair<String, Boolean>? =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val now = System.currentTimeMillis()
                        when (entry) {
                            is QuickEntry.Record -> {
                                val name = context.getString(HEALTH_METRIC_LABELS.getValue(entry.metric))
                                if (!app.healthPrefs.tracked(entry.metric)) return@runCatching context.getString(R.string.health_quick_not_tracked, name) to false
                                val reading = HealthParse.reading(entry.metric, entry.value, null).getOrNull() ?: return@runCatching context.getString(R.string.health_add_failed) to false
                                app.health.upsert(Measurement(metric = entry.metric, takenAt = now, reading = reading, source = HealthToday.MANUAL))
                                context.getString(R.string.health_quick_saved, "$name ${HealthFormat.value(entry.metric, reading)}") to true
                            }
                            is QuickEntry.Water -> {
                                repeat(entry.glasses) { HealthToday.addWater(app.health, now) }
                                context.getString(R.string.health_quick_saved, context.resources.getQuantityString(R.plurals.health_quick_glasses, entry.glasses, entry.glasses)) to true
                            }
                            is QuickEntry.Dose -> {
                                val needle = entry.name.lowercase()
                                val med = app.healthBook.meds().filter { needle in it.name.lowercase() || it.name.lowercase() in needle }.singleOrNull() ?: return@runCatching null
                                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
                                val dues = MedSchedule.dues(med, today, today + 86_400_000L, zone)
                                val logs = app.healthBook.doses(today, today + 86_400_000L)
                                val due = dues.filter { d -> logs.none { it.medId == med.id && it.dueAt == d } }.minByOrNull { abs(it - now) } ?: return@runCatching null
                                app.healthDesk.medicines.answer(DoseKey(med.id, due), DoseStatus.TAKEN)
                                context.getString(R.string.health_quick_saved, "${med.name} ${med.dose}") to true
                            }
                        }
                    }.getOrElse { context.getString(R.string.health_add_failed) to false }
                }
            if (outcome == null) {
                // A dose the phone cannot place (no such medicine, or none open today): Clavent asks.
                onAsk(t)
                result = null
            } else {
                result = outcome
            }
            text = ""
        }
    }

    Column(Modifier.fillMaxWidth().background(pageGround).imePadding().padding(horizontal = Space.page, vertical = Space.sm)) {
        result?.let { (msg, ok) -> Text(msg, Modifier.padding(bottom = Space.xs), style = MaterialTheme.typography.bodySmall, color = if (ok) Cp.colors.success else Cp.colors.error) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedTextField(
                text,
                {
                    text = it
                    result = null
                },
                Modifier.weight(1f),
                singleLine = true,
                shape = Radius.xl,
                placeholder = { Text(stringResource(R.string.health_quick_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
            )
            CpIconButton(CpIcons.ArrowUp, stringResource(R.string.health_quick_send), { submit() }, tint = Cp.colors.accent)
        }
    }
}
