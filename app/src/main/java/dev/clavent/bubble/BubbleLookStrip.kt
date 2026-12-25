package dev.clavent.bubble

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/**
 * What Clavent can do with the screen underneath, in one quiet row: ask what it is, have it summed up or translated, or
 * "Bunu yap…", which alone opens a field for the instruction (A4/A5). The host runs the privacy gate and the preview.
 */
@Composable
fun BubbleLookStrip(
    onAsk: () -> Unit,
    modifier: Modifier = Modifier,
    onDo: (String?) -> Unit = {},
    more: List<Pair<Int, () -> Unit>> = emptyList(),
) {
    var text by remember { mutableStateOf("") }
    var doMode by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            CpChip(stringResource(R.string.bubble_look_what), onClick = onAsk)
            CpChip(stringResource(R.string.bubble_do_what), onClick = { doMode = !doMode }, active = doMode)
            more.forEach { (label, act) -> CpChip(stringResource(label), onClick = act) }
        }
        if (doMode) {
            Column(Modifier.padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                LookTextRow(
                    text = text,
                    onTextChange = { text = it },
                    onSend = { onDo(text.trim().ifEmpty { null }) },
                    hint = stringResource(R.string.bubble_do_hint),
                    sendDesc = stringResource(R.string.bubble_do_send_desc),
                )
                Text(
                    stringResource(R.string.bubble_do_note),
                    Modifier.padding(start = Space.md),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
        }
    }
}

/** The instruction for "Bunu yap…": hinted field plus the round send button. */
@Composable
private fun LookTextRow(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    hint: String,
    sendDesc: String,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.xl).background(c.bgModule)
            .hairline(Radius.xl, c.border)
            .padding(start = Space.md, top = Space.xs, bottom = Space.xs, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) {
                Text(
                    hint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.labelTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(color = c.labelPrimary),
                cursorBrush = SolidColor(c.accent),
                maxLines = LOOK_TEXT_MAX_LINES,
            )
        }
        Box(
            Modifier.size(Space.touch).clip(Radius.xl).background(c.accent)
                .clickable(role = Role.Button, onClickLabel = sendDesc, onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                CpIcons.ArrowUp,
                sendDesc,
                Modifier.size(22.dp),
                tint = c.onAccent,
            )
        }
    }
}

/**
 * The "ne gönderilecek" preview (A3, Stitch 47 sheet): app name, redaction count and text excerpt,
 * with Gönder / İptal. The screenshot thumbnail renders only when [thumbnail] is passed, i.e. an
 * image really is being sent; the text look flow passes none.
 */
@Composable
fun ScreenSendPreviewCard(
    preview: ScreenSendPreviewUi,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    thumbnail: ImageBitmap? = null,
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
            icon = CpIcons.Shield,
            title = stringResource(R.string.screen_preview_title),
            meta = stringResource(R.string.screen_preview_meta, preview.appLabel, preview.redactionCount),
        )
        if (preview.backgroundWorkRunning) {
            Text(
                stringResource(R.string.screen_preview_background_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        if (preview.excerpt.isNotBlank()) {
            ScreenInsetText(preview.excerpt)
        }
        if (preview.hasImage && thumbnail != null) {
            Image(
                thumbnail,
                contentDescription = null,
                modifier = Modifier.size(PREVIEW_THUMB_DP.dp).clip(Radius.lg),
            )
        }
        Text(
            stringResource(R.string.screen_preview_note),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
        ScreenPreviewButtons(
            sendLabel = stringResource(R.string.screen_preview_send),
            onSend = onSend,
            onCancel = onCancel,
        )
    }
}

private const val LOOK_TEXT_MAX_LINES = 3
private const val PREVIEW_THUMB_DP = 72
