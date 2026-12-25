package dev.clavent.ui.theme

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Small group caption above a [GroupCard] ("MODEL", "YETENEKLER"). Read as a heading by TalkBack. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        captionCase(text, LocalConfiguration.current.locales[0]),
        modifier.searchAnchor(text).padding(start = Space.lg, top = Space.lg, bottom = Space.sm).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.labelSecondary,
    )
}

/** Upper-cases a caption in the UI language (Turkish i → İ, not I). */
fun captionCase(
    text: String,
    locale: Locale,
): String = text.uppercase(locale)

/** The card of every screen (2.0/Stitch): layer-1 fill, hairline border, 20 dp corners. Rows inside pad themselves. */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Cp.colors
    Column(
        modifier.fillMaxWidth().clip(Radius.xl).panelFill().hairline(Radius.xl, c.border),
        content = content,
    )
}

/** Round module holding a row's icon at its left edge. */
@Composable
fun RowIcon(
    icon: ImageVector,
    tint: Color = Cp.colors.accentText,
) {
    Box(Modifier.size(RowIconSize).clip(CircleShape).background(Cp.colors.bgModule), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
    }
}

/** Hairline between two rows of a card, inset to the text column ([icon]: the rows above and below carry a [RowIcon]). */
@Composable
fun RowDivider(icon: Boolean = false) {
    HorizontalDivider(
        Modifier.padding(start = if (icon) Space.lg + RowIconSize + Space.md else Space.lg),
        thickness = Hairline,
        color = Cp.colors.border,
    )
}

/** Title over an optional second line: the text column shared by every row, so all rows read the same. */
@Composable
fun RowText(
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    titleColor: Color = Cp.colors.labelPrimary,
    summaryLines: Int = Int.MAX_VALUE,
) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
        if (summary != null) {
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
                maxLines = summaryLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A row that opens something: icon, title, optional second line, the current state on the right, and a chevron. */
@Composable
fun SettingsRow(
    title: String,
    status: String? = null,
    summary: String? = null,
    icon: ImageVector? = null,
    statusTone: Color = Cp.colors.labelSecondary,
    divider: Boolean = true,
    summaryLines: Int = 2,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = RowHeight)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = title, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        if (icon != null) RowIcon(icon)
        RowText(
            title,
            summary,
            Modifier.weight(1f),
            titleColor = if (enabled) Cp.colors.labelPrimary else Cp.colors.labelCaption,
            summaryLines = summaryLines,
        )
        if (status != null) {
            Text(status, style = MaterialTheme.typography.bodyMedium, color = statusTone, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(CpIcons.ChevronRight, null, Modifier.size(18.dp), tint = Cp.colors.labelTertiary)
    }
    if (divider) RowDivider(icon != null)
}

/** A row that is one switch for touch and TalkBack. */
@Composable
fun SwitchRow(
    title: String,
    summary: String?,
    checked: Boolean,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    divider: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = RowHeight)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        if (icon != null) RowIcon(icon)
        RowText(title, summary, Modifier.weight(1f), titleColor = if (enabled) Cp.colors.labelPrimary else Cp.colors.labelCaption)
        CpSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
    if (divider) RowDivider(icon != null)
}

private val RowIconSize = 40.dp
private val RowHeight = 56.dp

/** A full page on the grey background with the standard side margin and vertical scroll. */
@Composable
fun PageScaffold(
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().page()
            .then(if (scrollable) Modifier.verticalScroll(scroll) else Modifier)
            .padding(horizontal = Space.page, vertical = Space.sm).then(modifier),
        content = content,
    )
}
