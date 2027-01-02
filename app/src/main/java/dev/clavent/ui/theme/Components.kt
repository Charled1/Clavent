package dev.clavent.ui.theme

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Touch target of [CpIconButton]: at least [Space.touch], never smaller than what is drawn. */
fun iconButtonTarget(visibleSize: Dp): Dp = maxOf(Space.touch, visibleSize)

/**
 * Icon button with a 48 dp touch target whatever the visible size. [container] draws a filled circle behind the icon
 * (send, stop); without it only the ripple shows. Presses scale it slightly; the scale runs in the draw phase.
 */
@Composable
fun CpIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Cp.colors.labelSecondary,
    container: Color = Color.Transparent,
    visibleSize: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    haptic: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) PRESS_SCALE else 1f, Motion.snap(), label = "press")
    val feedback = LocalHapticFeedback.current
    Box(
        modifier.size(iconButtonTarget(visibleSize)).clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            onClickLabel = label,
            role = Role.Button,
        ) {
            if (haptic) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(visibleSize).graphicsLayer {
                scaleX = scale
                scaleY = scale
            }.clip(CircleShape).background(container)
                .indication(source, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, Modifier.size(iconSize), tint = if (enabled) tint else Cp.colors.labelCaption)
        }
    }
}

/** Something that hangs under one screen's own header, wherever that screen draws it: the area's two views. */
class UnderTitle(
    val title: String,
    val content: @Composable () -> Unit,
)

val LocalUnderTitle = compositionLocalOf<UnderTitle?> { null }

/** Screen header: optional leading button, a one-line title, trailing actions. 56 dp tall, no elevation. */
@Composable
fun CpTopBar(
    title: String,
    modifier: Modifier = Modifier,
    leading: @Composable (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /** A small second line under the title (the chat: "Clavent · model · mode"). */
    subtitle: String? = null,
) {
    val under = LocalUnderTitle.current?.takeIf { it.title == title }
    if (under != null) {
        Column(modifier.fillMaxWidth()) {
            CompositionLocalProvider(LocalUnderTitle provides null) { CpTopBar(title, Modifier, leading, actions, subtitle) }
            under.content()
        }
        return
    }
    Row(
        modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading() else Box(Modifier.size(Space.md))
        Column(Modifier.weight(1f).padding(horizontal = Space.xs)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = Cp.colors.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = Cp.colors.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/** Pill for a current choice ("Opus · Yüksek") or a toggle; always at least [Space.touch] tall. */
@Composable
fun CpChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
) {
    val c = Cp.colors
    Row(
        modifier.heightIn(min = Space.touch).clip(CircleShape)
            .background(if (active) c.accentSoft else c.bgModule)
            .clickable(onClickLabel = text, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = if (active) c.accentText else c.labelSecondary)
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (active) c.accentText else c.labelSecondary, maxLines = 1)
    }
}

/**
 * The one button of the app (2.0/Stitch): a full pill. [primary] is filled with the accent (or red for [danger]), the
 * others have a hairline outline. Always at least [Space.touch] tall; the caller gives it width with a weight or
 * fillMaxWidth.
 */
@Composable
fun CpButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    enabled: Boolean = true,
    danger: Boolean = false,
    icon: ImageVector? = null,
    /** The action runs right now: a small spinner takes the icon's place and taps are ignored. */
    busy: Boolean = false,
) {
    val c = Cp.colors
    val bg =
        when {
            !primary -> Color.Transparent
            !enabled -> c.bgModule
            danger -> c.error
            else -> c.accent
        }
    val fg =
        when {
            !enabled -> c.labelCaption
            // White on the light red, near-black on the brighter dark red (see ContrastTest).
            primary && danger -> MaterialTheme.colorScheme.onError
            primary -> c.onAccent
            danger -> c.error
            else -> c.labelPrimary
        }
    Row(
        modifier.heightIn(min = Space.touch).clip(CircleShape).background(bg)
            .let { if (primary) it else it.hairline(CircleShape, c.borderStrong) }
            .clickable(enabled = enabled && !busy, onClickLabel = text, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.CenterHorizontally),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), color = fg, strokeWidth = 2.dp)
        } else if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = fg)
        }
        // Two lines rather than a cut word: Turkish labels are long and the user may run a large font.
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Switch in the accent colour (2.0/Stitch). A null [onCheckedChange] suits a row that is itself toggleable. */
@Composable
fun CpSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = Cp.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors =
            SwitchDefaults.colors(
                checkedTrackColor = c.accent,
                checkedThumbColor = c.onAccent,
                uncheckedTrackColor = c.bgModule,
                uncheckedThumbColor = c.labelTertiary,
                uncheckedBorderColor = c.labelTertiary,
                disabledCheckedTrackColor = c.accent.copy(alpha = 0.38f),
                disabledCheckedThumbColor = c.onAccent.copy(alpha = 0.7f),
                disabledUncheckedTrackColor = c.bgModule.copy(alpha = 0.6f),
                disabledUncheckedThumbColor = c.labelTertiary.copy(alpha = 0.6f),
                disabledUncheckedBorderColor = c.labelTertiary.copy(alpha = 0.4f),
            ),
    )
}

/**
 * A filter or choice pill: filled accent when [selected], a hairline outline otherwise. 40 dp tall with a 48 dp touch
 * target. [multi] says several pills of the row can be on at once (TalkBack then reads a checkbox, not a radio button).
 */
@Composable
fun CpFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    multi: Boolean = false,
) {
    val c = Cp.colors
    val fg =
        when {
            selected -> c.onAccent
            !enabled -> c.labelCaption
            else -> c.labelSecondary
        }
    val choose =
        if (multi) {
            Modifier.toggleable(selected, enabled = enabled, role = Role.Checkbox) { onClick() }
        } else {
            Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        }
    Row(
        modifier.minimumInteractiveComponentSize().heightIn(min = 40.dp).clip(CircleShape)
            .background(if (selected) c.accent else c.bgLayer1)
            .let { if (selected) it else it.hairline(CircleShape, c.borderStrong) }
            .then(choose)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = fg)
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Two to four exclusive views or modes in one pill track; the current one is filled with the accent. */
@Composable
fun CpSegmented(
    labels: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Row(
        modifier.fillMaxWidth().clip(CircleShape).background(c.bgModule).selectableGroup().padding(Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier.weight(1f).heightIn(min = Space.touch).clip(CircleShape)
                    .background(if (on) c.accent else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onPick(index) }
                    .searchAnchor(label)
                    .padding(horizontal = Space.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) c.onAccent else c.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Three dots that pulse in turn: Claude is working and nothing has been written yet. */
@Composable
fun ThinkingDots(
    modifier: Modifier = Modifier,
    color: Color = Cp.colors.labelTertiary,
) {
    val transition = rememberInfiniteTransition(label = "thinking")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                0.25f,
                0.25f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 1200
                        0.25f at 0
                        1f at 200 + i * 160
                        0.25f at 600 + i * 160
                    },
                    RepeatMode.Restart,
                ),
                label = "dot$i",
            )
            // Read in the draw phase only: the dots never recompose while they pulse.
            Box(Modifier.size(7.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(color))
        }
    }
}

private const val PRESS_SCALE = 0.95f
