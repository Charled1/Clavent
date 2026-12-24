package dev.clavent.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Explanatory text inside a [GroupCard], lined up with the rows around it. */
@Composable
fun CardNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelTertiary,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

/** Explanatory text on the page ground, under or above a card. */
@Composable
fun PageNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelTertiary,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(horizontal = Space.lg),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

/** A heading with several cards (or other blocks) under it, spaced like the rest of the page. One card: use [Group]. */
@Composable
fun TitledSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        SectionHeader(title)
        Column(verticalArrangement = Arrangement.spacedBy(Space.md), content = content)
    }
}

/** The "add / import / open" row that closes a card: an accent icon and label, the whole width tappable. [danger]: red. */
@Composable
fun ActionRow(
    title: String,
    icon: ImageVector = CpIcons.Plus,
    enabled: Boolean = true,
    divider: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tone =
        when {
            !enabled -> Cp.colors.labelCaption
            danger -> Cp.colors.error
            else -> Cp.colors.accentText
        }
    Row(
        Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tone)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = tone)
    }
    if (divider) RowDivider()
}

/**
 * A card row whose state reads under its title and whose action sits on the right. The state never shares the title's
 * line, so a long Turkish status wraps as a sentence instead of letter by letter.
 */
@Composable
fun StateRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    /** Coloured dot plus text: the live state. */
    state: Pair<Color, String>? = null,
    divider: Boolean = false,
    /** Off inside a block that already pads its content. */
    inset: Boolean = true,
    action: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = 56.dp)
            .then(if (inset) Modifier.padding(horizontal = Space.lg, vertical = Space.md) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        if (icon != null) RowIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            RowText(title, summary)
            if (state != null) {
                // Top, not centre: the dot belongs to the first line when a long state wraps.
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Box(Modifier.padding(top = StateDotTop)) { StateDot(state.first) }
                    Text(state.second, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                }
            }
        }
        action()
    }
    if (divider) RowDivider(icon != null)
}

/** Puts the 6 dp dot in the middle of the first 20 dp text line. */
private val StateDotTop = 7.dp

/** Title (and optional summary) above a [CpSegmented]: two to four exclusive choices inside a card. */
@Composable
fun ChoiceRow(
    title: String?,
    labels: List<String>,
    selected: Int,
    summary: String? = null,
    divider: Boolean = false,
    onPick: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (title != null) RowText(title, summary, Modifier.searchAnchor(title))
        CpSegmented(labels, selected, onPick)
    }
    if (divider) RowDivider()
}

/** Title with its current value on the right, a slider, and an optional note. */
@Composable
fun SliderRow(
    title: String,
    value: Int,
    range: IntRange,
    step: Int = 1,
    valueText: String = value.toString(),
    summary: String? = null,
    note: String? = null,
    enabled: Boolean = true,
    divider: Boolean = false,
    onValue: (Int) -> Unit,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().searchAnchor(title).padding(horizontal = Space.lg, vertical = Space.md)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            RowText(title, summary, Modifier.weight(1f), titleColor = if (enabled) c.labelPrimary else c.labelCaption)
            Text(
                valueText,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) c.accentText else c.labelCaption,
            )
        }
        CpSlider(value, range, step, enabled, onValue)
        if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
    }
    if (divider) RowDivider()
}

/** Whole-number slider: it snaps to [step] without drawing a dot for every stop, which turned long ranges into noise. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CpSlider(
    value: Int,
    range: IntRange,
    step: Int = 1,
    enabled: Boolean = true,
    onValue: (Int) -> Unit,
) {
    val c = Cp.colors
    val colors =
        SliderDefaults.colors(
            thumbColor = c.accent,
            activeTrackColor = c.accent,
            inactiveTrackColor = c.bgModule,
            disabledThumbColor = c.borderStrong,
            disabledActiveTrackColor = c.borderStrong,
            disabledInactiveTrackColor = c.bgModule,
        )
    Slider(
        value = value.toFloat(),
        onValueChange = { raw -> onValue(snapToStep(raw, range, step)) },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = ((range.last - range.first) / step - 1).coerceAtLeast(0),
        enabled = enabled,
        colors = colors,
        track = { state -> SliderDefaults.Track(state, enabled = enabled, colors = colors, drawStopIndicator = null, drawTick = { _, _ -> }) },
    )
}

/** The stop of [range] nearest to [raw], counted from the range's start. */
internal fun snapToStep(
    raw: Float,
    range: IntRange,
    step: Int,
): Int = (range.first + Math.round((raw - range.first) / step) * step).coerceIn(range)
