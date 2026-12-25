package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine

/** "Neden soruyorum?" under the panel; the reasons fold open from it. */
@Composable
internal fun ApprovalWhyLink(onToggle: () -> Unit) {
    val label = stringResource(R.string.approval_why_link)
    Text(
        label,
        Modifier.padding(horizontal = Space.page + Space.sm).clickable(role = Role.Button, onClick = onToggle)
            .heightIn(min = Space.touch).wrapContentHeight(),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.labelTertiary,
    )
}

/** The chat top bar's mode pill (Stitch 01): a dot plus the mode label ("Sor modu"); tap to change. */
@Composable
internal fun ApprovalChatModePill(
    label: String,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.heightIn(min = Space.touch).clip(CircleShape).panelFill().panelLine(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        StateDot(c.accent, APPROVAL_MODE_DOT_DP.dp)
        Text(label, style = MaterialTheme.typography.labelLarge, color = c.labelPrimary, maxLines = 1)
    }
}

private const val APPROVAL_MODE_DOT_DP = 8
