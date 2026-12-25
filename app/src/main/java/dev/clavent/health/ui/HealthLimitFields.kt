package dev.clavent.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthPrefs
import dev.clavent.health.Limits
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.GroupRow
import dev.clavent.ui.theme.Space

/** The metrics a limit makes sense for (height has none). */
val LIMIT_METRICS = HealthMetric.entries - HealthMetric.HEIGHT

/**
 * Settings › Health: the user's own low and high line for [m]; empty = no alert (no defaults, user decision). One row
 * shows what is set; the fields and their explanation open under it, so a page of ten measurements stays short.
 */
@Composable
fun HealthLimitFields(
    prefs: HealthPrefs,
    m: HealthMetric,
) {
    var open by rememberSaveable(m) { mutableStateOf(false) }
    val version by prefs.version.collectAsState()
    val now = remember(version) { prefs.limits(m) }
    GroupRow(
        stringResource(R.string.settings_health_limits_title),
        onClick = { open = !open },
        divider = false,
    ) {
        val text = limitsText(now) ?: stringResource(R.string.settings_health_limits_none)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        Icon(if (open) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.size(18.dp), tint = Cp.colors.labelTertiary)
    }
    if (open) LimitInputs(prefs, m, now)
}

/** "50–100", "≥ 50" or "≤ 100"; null when neither side is set. */
internal fun limitsText(limits: Limits): String? {
    val low = limits.low?.let(::plain)
    val high = limits.high?.let(::plain)
    return when {
        low != null && high != null -> "$low–$high"
        low != null -> "≥ $low"
        high != null -> "≤ $high"
        else -> null
    }
}

@Composable
private fun LimitInputs(
    prefs: HealthPrefs,
    m: HealthMetric,
    now: Limits,
) {
    var low by rememberSaveable(m) { mutableStateOf(now.low?.let(::plain).orEmpty()) }
    var high by rememberSaveable(m) { mutableStateOf(now.high?.let(::plain).orEmpty()) }

    fun save() = prefs.setLimits(m, Limits(low.replace(',', '.').toDoubleOrNull(), high.replace(',', '.').toDoubleOrNull()))
    Column(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(if (m == HealthMetric.BLOOD_PRESSURE) R.string.settings_health_limits_bp else R.string.settings_health_limits),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            OutlinedTextField(
                low,
                {
                    low = it
                    save()
                },
                Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_health_low)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            OutlinedTextField(
                high,
                {
                    high = it
                    save()
                },
                Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_health_high)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
    }
}

private fun plain(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
