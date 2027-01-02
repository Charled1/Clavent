package dev.clavent.health.ui

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.health.BreathCycle
import dev.clavent.health.EntryType
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthEntry
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SectionHeader
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TRIGGERS =
    listOf(
        R.string.health_trigger_work,
        R.string.health_trigger_sleep,
        R.string.health_trigger_family,
        R.string.health_trigger_money,
        R.string.health_trigger_health,
        R.string.health_trigger_traffic,
    )

/** ADR-0045 slice 5: stress as the user rates it (manual only, user decision) and 4-4-6 breathing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MindTab(
    book: HealthBook,
    zone: ZoneId,
) {
    val scope = rememberCoroutineScope()
    var score by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var saved by remember { mutableStateOf(false) }
    val tick by book.changes().collectAsState(0L)
    val recent by produceState(emptyList<HealthEntry>(), tick) {
        value =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                runCatching { book.entries(EntryType.STRESS, now - 7 * 86_400_000L, now + 60_000L) }.getOrDefault(emptyList())
            }
    }
    val triggerNames = TRIGGERS.map { stringResource(it) }

    GroupCard {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(R.string.health_stress_title), fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            Text(stringResource(R.string.health_stress_hint), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                (1..10).forEach { n ->
                    val on = n == score
                    val label = stringResource(R.string.health_stress_score, n)
                    Box(
                        Modifier.weight(1f).height(Space.touch).clip(Radius.sm).background(if (on) Cp.colors.accent else Cp.colors.bgModule)
                            .semantics {
                                contentDescription = label
                                selected = on
                            }.clickable(role = Role.RadioButton) {
                                score = n
                                saved = false
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("$n", color = if (on) Cp.colors.bgBase else Cp.colors.labelSecondary, style = MaterialTheme.typography.labelMedium) }
                }
            }
            Text(stringResource(R.string.health_stress_triggers), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                triggerNames.forEach { t ->
                    CpChip(t, {
                        picked = if (t in picked) picked - t else picked + t
                        saved = false
                    }, active = t in picked)
                }
            }
            CpButton(if (saved) stringResource(R.string.health_stress_saved) else stringResource(R.string.health_save), {
                val s = score
                val tags = picked
                scope.launch(Dispatchers.IO) {
                    runCatching { book.saveEntry(HealthEntry(type = EntryType.STRESS, at = System.currentTimeMillis(), title = "", score = s, tags = tags)) }
                }
                saved = true
                score = 0
                picked = emptyList()
            }, Modifier.fillMaxWidth(), enabled = score in 1..10)
        }
    }
    if (recent.isNotEmpty()) {
        SectionHeader(stringResource(R.string.health_stress_recent))
        val fmt = remember { DateTimeFormatter.ofPattern("dd.MM HH:mm") }
        GroupCard {
            recent.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md)) {
                    Text(
                        stringResource(R.string.health_stress_score, e.score ?: 0) + (if (e.tags.isEmpty()) "" else " · " + e.tags.joinToString()),
                        Modifier.weight(1f),
                        color = Cp.colors.labelPrimary,
                    )
                    Text(fmt.format(Instant.ofEpochMilli(e.at).atZone(zone)), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                }
            }
        }
    }
    Breathing()
}

@Composable
private fun Breathing() {
    val context = LocalContext.current
    val reduce = remember { runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    var running by rememberSaveable { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) elapsed = withFrameMillis { it } - start
    }
    val (phase, _) = BreathCycle.at(elapsed)
    val size = if (reduce) 1f else BreathCycle.size(elapsed)
    val accent = Cp.colors.accent
    GroupCard(Modifier.padding(top = Space.md)) {
        Column(Modifier.fillMaxWidth().padding(Space.lg), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(R.string.health_breath_title), fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            Text(stringResource(R.string.health_breath_desc), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            if (running) {
                Box(Modifier.size(160.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(160.dp)) {
                        drawCircle(accent.copy(alpha = 0.18f), radius = this.size.minDimension / 2)
                        drawCircle(accent.copy(alpha = 0.55f), radius = axis(size, 1, this.size.minDimension / 2, this.size.minDimension / 2 * 0.45f))
                    }
                    Text(
                        stringResource(
                            when (phase) {
                                BreathCycle.Phase.IN -> R.string.health_breath_in
                                BreathCycle.Phase.HOLD -> R.string.health_breath_hold
                                BreathCycle.Phase.OUT -> R.string.health_breath_out
                            },
                        ),
                        color = Cp.colors.labelPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            CpButton(stringResource(if (running) R.string.health_breath_stop else R.string.health_breath_start), {
                running = !running
                elapsed = 0L
            }, Modifier.fillMaxWidth(), primary = !running)
        }
    }
}
