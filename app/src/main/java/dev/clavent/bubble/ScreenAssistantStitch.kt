package dev.clavent.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.settings.StitchIconCircle
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/** The sheet's drag handle (Stitch 47): a short centred pill at the top of a preview card. */
@Composable
internal fun ScreenSheetHandle(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(SHEET_HANDLE_WIDTH.dp)
                .height(SHEET_HANDLE_HEIGHT.dp)
                .clip(Radius.xl)
                .background(Cp.colors.labelTertiary.copy(alpha = SHEET_HANDLE_ALPHA)),
        )
    }
}

/** A preview card's header (Stitch 47): round icon module, semibold title and the quiet meta line. */
@Composable
internal fun ScreenPreviewHeader(
    icon: ImageVector,
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        StitchIconCircle(icon)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The excerpt / instruction inset (Stitch 47): module fill with the accent bar down its left edge. */
@Composable
internal fun ScreenInsetText(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = SCREEN_INSET_MAX_LINES,
) {
    val c = Cp.colors
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max)
            .clip(Radius.xl)
            .background(c.bgModule)
            .hairline(Radius.xl, c.border),
    ) {
        Box(Modifier.width(Space.xs).fillMaxHeight().background(c.accent))
        Text(
            text,
            Modifier.padding(Space.md),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A preview card's İptal / send row (Stitch 47): end-packed, the send pill in the accent fill. */
@Composable
internal fun ScreenPreviewButtons(
    sendLabel: String,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Space.touch)) {
            Text(
                stringResource(R.string.screen_preview_cancel),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
            )
        }
        Box(
            Modifier
                .heightIn(min = Space.touch)
                .clip(CircleShape)
                .background(c.accent)
                .clickable(role = Role.Button, onClickLabel = sendLabel, onClick = onSend)
                .padding(horizontal = Space.lg, vertical = Space.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                sendLabel,
                style = MaterialTheme.typography.labelLarge,
                color = c.onAccent,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private const val SCREEN_INSET_MAX_LINES = 3
private const val SHEET_HANDLE_WIDTH = 36
private const val SHEET_HANDLE_HEIGHT = 4
private const val SHEET_HANDLE_ALPHA = 0.45f
