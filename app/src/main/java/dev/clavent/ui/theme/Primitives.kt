package dev.clavent.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

fun Modifier.hairline(
    shape: Shape,
    color: Color,
) = border(Hairline, color, shape)

/** Settings-style group: caption above a [GroupCard] whose rows are separated by dividers, with an optional footnote. */
@Composable
fun Group(
    title: String?,
    modifier: Modifier = Modifier,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Cp.colors
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionHeader(title)
        GroupCard(content = content)
        if (footer != null) {
            Text(
                footer,
                Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelCaption,
            )
        }
    }
}

/** One row in a [Group]: optional round icon, title + summary, trailing content. */
@Composable
fun GroupRow(
    title: String,
    summary: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    divider: Boolean = true,
    /** Non-null: the whole row is one switch for touch and TalkBack. */
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    /** Destructive action: red title. */
    danger: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = Cp.colors
    val action =
        when {
            checked != null && onCheckedChange != null -> Modifier.toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
            else -> Modifier
        }
    Row(
        Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = 56.dp).then(action).padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        if (icon != null) RowIcon(icon, if (danger) c.error else c.accentText)
        RowText(title, summary, Modifier.weight(1f), titleColor = if (danger) c.error else c.labelPrimary)
        trailing()
        if (checked != null) CpSwitch(checked = checked, onCheckedChange = null)
    }
    if (divider) RowDivider(icon != null)
}

/** Small colored dot for state (running, ok, warning). */
@Composable
fun StateDot(
    color: Color,
    size: Dp = 6.dp,
) = Box(Modifier.size(size).clip(CircleShape).background(color))

/** Pill tag ("açık", "günlük 08:00"). */
@Composable
fun Tag(
    text: String,
    tone: Color = Cp.colors.labelTertiary,
) {
    val c = Cp.colors
    Text(
        text,
        Modifier.clip(CircleShape).background(c.bgModule).padding(horizontal = Space.sm, vertical = Space.xxs),
        style = MaterialTheme.typography.labelSmall,
        color = tone,
    )
}
