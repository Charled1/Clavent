package dev.clavent.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow

/** Soft amber band under the Settings search: the one thing that most needs fixing, and a "Fix" action. One TalkBack node. */
@Composable
fun HealthBanner(
    text: String,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.lg).background(c.warnSoft)
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onAction)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f).padding(end = Space.md),
            style = MaterialTheme.typography.bodyMedium,
            color = c.onWarnSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(action, style = MaterialTheme.typography.labelLarge, color = c.onWarnSoft)
    }
}
