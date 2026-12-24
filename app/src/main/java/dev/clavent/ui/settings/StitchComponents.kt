package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.R
import dev.clavent.notify.QuietHours
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.RowIcon
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.SwitchRow

/** The shared [GroupCard] under its settings name. */
@Composable
internal fun StitchCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = GroupCard(modifier, content)

/** The shared [RowIcon] under its settings name. */
@Composable
internal fun StitchIconCircle(
    icon: ImageVector,
    tint: Color = Cp.colors.accentText,
) = RowIcon(icon, tint)

/** A live status line: coloured dot plus text, as under a connection card's title. */
@Composable
internal fun StitchStatusLine(
    dot: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        StateDot(dot)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Pill action at a card's right edge ("Aç", "Eşleştir"): outlined, or accent-filled when [filled]. */
@Composable
internal fun StitchPill(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    filled: Boolean = false,
) = CpButton(text, onClick, primary = filled, enabled = enabled)

/** The shared [SwitchRow] under its settings name. */
@Composable
internal fun StitchSwitchRow(
    title: String,
    desc: String?,
    checked: Boolean,
    icon: ImageVector? = null,
    divider: Boolean = false,
    onChange: (Boolean) -> Unit,
) = SwitchRow(title, desc, checked, icon, divider = divider, onChange = onChange)

/** The time picker for one end of a window; [initial] is the stored "HH:mm" (or null), [fallback] when unset. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StitchTimeDialog(
    initial: String?,
    fallback: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val (h, m) = QuietHours.parse(initial) ?: QuietHours.parse(fallback) ?: (0 to 0)
    val state = rememberTimePickerState(h, m, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.notify_quiet_pick)) },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = { onPick(QuietHours.format(state.hour, state.minute)) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}

/** The settings search field (Stitch 36): a filled pill on the page ground, above the status pill. */
@Composable
internal fun StitchSearchField(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    CpSearchField(query, onQuery, stringResource(R.string.settings_search), modifier)
}
