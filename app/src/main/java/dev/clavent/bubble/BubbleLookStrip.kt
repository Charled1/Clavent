package dev.clavent.bubble

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/**
 * The "Bu ne?" strip from the bubble card (mockup 47): a "Bu ne?" chip that asks about the current
 * screen at once, a "Bunu yap…" chip that switches the text row to an instruction (A4/A5), and the
 * shield note that the screen is read only on tap. Sending hands the text to [onAsk] or [onDo]; the
 * host runs the privacy gate and the preview either way.
 */
@Composable
fun BubbleLookStrip(
    onAsk: (String?) -> Unit,
    modifier: Modifier = Modifier,
    onDo: (String?) -> Unit = {},
) {
    val c = Cp.colors
    var text by remember { mutableStateOf("") }
    var doMode by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        LookModeChips(
            doMode = doMode,
            onWhat = {
                doMode = false
                onAsk(null)
            },
            onDoSelect = { doMode = true },
        )
        LookTextRow(
            text = text,
            onTextChange = { text = it },
            onSend = {
                val typed = text.trim().ifEmpty { null }
                if (doMode) onDo(typed) else onAsk(typed)
            },
            hint = stringResource(if (doMode) R.string.bubble_do_hint else R.string.bubble_look_hint),
            sendDesc = stringResource(if (doMode) R.string.bubble_do_send_desc else R.string.bubble_look_send_desc),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(CpIcons.Shield, null, Modifier.size(14.dp), tint = c.accentText)
            Text(
                stringResource(if (doMode) R.string.bubble_do_note else R.string.bubble_look_only_on_tap),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
                maxLines = 1,
            )
        }
    }
}

/** The strip's two mode chips: "Bu ne?" asks at once; "Bunu yap…" only switches the text row's mode. */
@Composable
private fun LookModeChips(
    doMode: Boolean,
    onWhat: () -> Unit,
    onDoSelect: () -> Unit,
) {
    val c = Cp.colors
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        val what = stringResource(R.string.bubble_look_what)
        Box(
            Modifier.heightIn(min = Space.touch).clip(CircleShape).background(c.bgModule)
                .border(Hairline, c.borderStrong, CircleShape)
                .clickable(role = Role.Button, onClickLabel = what, onClick = onWhat)
                .padding(horizontal = Space.md, vertical = Space.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(what, style = MaterialTheme.typography.labelLarge, color = c.labelPrimary, maxLines = 1)
        }
        val doThis = stringResource(R.string.bubble_do_what)
        Box(
            Modifier.heightIn(min = Space.touch).clip(CircleShape)
                .background(if (doMode) c.accent else c.bgModule)
                .let { if (doMode) it else it.border(Hairline, c.borderStrong, CircleShape) }
                .clickable(role = Role.Button, onClickLabel = doThis, onClick = onDoSelect)
                .padding(horizontal = Space.md, vertical = Space.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                doThis,
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (doMode) c.onAccent else c.labelPrimary,
                maxLines = 1,
            )
        }
    }
}

/** The strip's optional short-text row: hinted field plus the round send button (mockup 47). */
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
