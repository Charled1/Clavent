package dev.clavent.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.health.GOAL_METRICS
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthPrefs
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import java.util.Locale

/** A goal as the user reads it: "2,75 L", "6 000 adım", "7:00 sa". */
@Composable
fun goalText(
    m: HealthMetric,
    v: Double,
): String =
    when (m) {
        HealthMetric.WATER -> stringResource(R.string.health_goal_water, String.format(Locale.getDefault(), "%.2f", v / 1000).trimEnd('0').trimEnd(',', '.'))
        HealthMetric.STEPS -> stringResource(R.string.health_goal_steps, v.toLong())
        HealthMetric.SLEEP -> stringResource(R.string.health_goal_sleep, "%d:%02d".format(v.toInt() / 60, v.toInt() % 60))
        else -> v.toLong().toString()
    }

/** Clavent's waiting suggestions on Today: accept as is, change, or dismiss. Nothing changes without the user. */
@Composable
fun GoalCards(prefs: HealthPrefs) {
    val version by prefs.version.collectAsState()
    val waiting = remember(version) { GOAL_METRICS.mapNotNull { m -> prefs.proposal(m)?.let { m to it } } }
    var editing by remember { mutableStateOf<Pair<HealthMetric, Double>?>(null) }
    waiting.forEach { (m, v) ->
        Column(
            Modifier.fillMaxWidth().clip(Radius.xl).panelFill().hairline(Radius.xl, Cp.colors.border).padding(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(stringResource(R.string.health_goal_proposal, stringResource(HEALTH_METRIC_LABELS.getValue(m))), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            Text(goalText(m, v), fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            Text(stringResource(R.string.health_goal_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                TextButton({ prefs.setProposal(m, null) }) { Text(stringResource(R.string.health_goal_dismiss)) }
                CpButton(stringResource(R.string.health_goal_change), { editing = m to v }, Modifier.weight(1f), primary = false)
                CpButton(stringResource(R.string.health_goal_accept), { prefs.accept(m, v) }, Modifier.weight(1f))
            }
        }
    }
    editing?.let { (m, v) ->
        val unit =
            stringResource(
                when (m) {
                    HealthMetric.WATER -> R.string.health_goal_unit_ml
                    HealthMetric.STEPS -> R.string.health_unit_steps
                    else -> R.string.health_goal_unit_min
                },
            )
        val ask =
            SayAsk(
                stringResource(HEALTH_METRIC_LABELS.getValue(m)),
                unit,
                stringResource(R.string.health_goal_accept),
                v.toLong().toString(),
                note = unit,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        SayDialog(ask, { editing = null }, ready = { (it.toLongOrNull() ?: 0) > 0 }) {
            it.toDoubleOrNull()?.let { goal -> prefs.accept(m, goal) }
            editing = null
            null
        }
    }
}
