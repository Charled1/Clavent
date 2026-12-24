package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.futures.Kind
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// Wording shared by the daily report cards (ADR-0095).

@Composable
internal fun reportKind(
    kind: Kind,
    demo: Boolean,
): String = stringResource(if (kind == Kind.REAL && demo) R.string.daily_kind_demo else tradeKindLabel(kind))

@Composable
internal fun ReportLine(
    label: String,
    value: String,
    tint: Color? = null,
) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    horizontalArrangement = Arrangement.spacedBy(Space.sm),
) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = tint ?: Cp.colors.labelSecondary)
}

@Composable
internal fun ReportBody(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
}

@Composable
internal fun ReportNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelSecondary,
) = Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
internal fun reportSign(value: Double): Color =
    when {
        value > 0 -> Cp.colors.success
        value < 0 -> Cp.colors.error
        else -> Cp.colors.labelSecondary
    }

internal fun reportUsdt(value: Double): String = signedCents(value) + " USDT"

internal fun reportDay(
    day: LocalDate,
    pattern: String,
): String = day.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))

internal fun reportMoment(at: Long): String =
    Instant
        .ofEpochMilli(at)
        .atZone(TradingDay.ZONE)
        .format(DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault()))
