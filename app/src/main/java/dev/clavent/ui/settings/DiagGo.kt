package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** A thing to do, written in iris; dim while it cannot be done. */
@Composable
internal fun DiagGo(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Cp.colors.accentText,
    onClick: () -> Unit,
) {
    Text(
        text,
        modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight(),
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) color else Cp.colors.labelTertiary,
    )
}
