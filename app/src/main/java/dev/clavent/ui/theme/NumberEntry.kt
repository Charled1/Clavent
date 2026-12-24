package dev.clavent.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import dev.clavent.R

/** The number a slider stands on; a tap lets it be typed: one value of a long range is hard to hit with a thumb. */
@Composable
internal fun NumberWord(
    title: String,
    value: Int,
    stops: SliderStops,
    enabled: Boolean,
    onValue: (Int) -> Unit,
) {
    var typing by remember { mutableStateOf(false) }
    val label = stringResource(R.string.number_type)
    Text(
        value.toString(),
        Modifier.clip(Radius.sm).clickable(enabled, onClickLabel = label, role = Role.Button) { typing = true },
        style = MaterialTheme.typography.titleMedium,
        color = if (enabled) Cp.colors.accentText else Cp.colors.labelCaption,
        textDecoration = if (enabled) TextDecoration.Underline else null,
    )
    if (typing) {
        NumberDialog(title, value, stops, onDismiss = { typing = false }) {
            typing = false
            onValue(it)
        }
    }
}

@Composable
private fun NumberDialog(
    title: String,
    value: Int,
    stops: SliderStops,
    onDismiss: () -> Unit,
    onValue: (Int) -> Unit,
) {
    val range = stops.range
    var typed by remember { mutableStateOf(value.toString()) }
    val number = typedNumber(typed, range, stops.step)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                typed,
                { typed = it },
                supportingText = { Text(stringResource(R.string.number_range, range.first, range.last)) },
                isError = number == null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { number?.let(onValue) }, enabled = number != null) {
                Text(stringResource(R.string.dialog_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** The stops of a slider: every [step] of [range]. */
internal class SliderStops(
    val range: IntRange,
    val step: Int,
)

/** What was typed as a stop of the slider; null when it is no number or lies outside [range]. */
internal fun typedNumber(
    text: String,
    range: IntRange,
    step: Int,
): Int? = text.trim().toIntOrNull()?.takeIf { it in range }?.let { snapToStep(it.toFloat(), range, step) }
