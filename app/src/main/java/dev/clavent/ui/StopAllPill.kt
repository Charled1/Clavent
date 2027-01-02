package dev.clavent.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.quick.StopAllActivity
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** Hepsini durdur: always in the same place on the home and in Kayıt. An open trade keeps its stop and stays open. */
@Composable
internal fun StopAllPill(onStop: (() -> Unit)? = null) {
    val c = Cp.colors
    val context = LocalContext.current
    // The question says what stops before anything does.
    val stop = onStop ?: { context.startActivity(StopAllActivity.intent(context)) }
    Box(
        Modifier.padding(end = Space.sm).heightIn(min = Space.touch).clip(CircleShape).border(1.5.dp, c.borderStrong, CircleShape)
            .clickable(role = Role.Button, onClick = stop).testTag("stop-all").padding(horizontal = Space.lg),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.stop_all_action), style = MaterialTheme.typography.labelLarge, color = c.labelPrimary, maxLines = 1)
    }
}
