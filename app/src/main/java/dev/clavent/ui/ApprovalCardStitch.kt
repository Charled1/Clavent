package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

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
