package dev.clavent.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/**
 * The "Bunu yap" plan preview (A4/A5, Stitch 47 sheet): what the user asked for, in which app, capped at
 * [ScreenActionPreviewUi.maxSteps] screen-changing steps. Confirming sends the turn; every step still
 * goes through the normal approval path, and a task scope for this app and this kind of step may answer
 * the following steps (ADR-0064).
 */
@Composable
fun ScreenActionPreviewCard(
    preview: ScreenActionPreviewUi,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Column(
        modifier.fillMaxWidth().clip(Radius.panel).background(c.bgLayer1)
            .hairline(Radius.panel, c.borderStrong)
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        ScreenSheetHandle()
        ScreenPreviewHeader(
            icon = CpIcons.Play,
            title = stringResource(R.string.screen_do_title),
            meta = stringResource(R.string.screen_do_meta, preview.appLabel, preview.maxSteps),
        )
        ScreenInsetText(preview.instruction)
        if (preview.hasPasswordField) {
            Text(
                stringResource(R.string.screen_do_password_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        Text(
            stringResource(R.string.screen_do_note),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
        ScreenPreviewButtons(
            sendLabel = stringResource(R.string.screen_do_title),
            onSend = onSend,
            onCancel = onCancel,
        )
    }
}
