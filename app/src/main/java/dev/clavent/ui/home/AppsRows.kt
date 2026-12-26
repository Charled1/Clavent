package dev.clavent.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.Space

@Composable
internal fun hueColor(hue: AreaHue): Color {
    val c = Cp.colors
    return when (hue) {
        AreaHue.VIOLET -> c.accentText
        AreaHue.GREEN -> c.success
        AreaHue.BLUE -> c.info
        AreaHue.AMBER -> c.warn
        AreaHue.PINK -> c.error
    }
}

/** The app's own glyph on its own colour; an old app that named no glyph keeps its first letter. */
@Composable
internal fun MiniAppFace(
    entry: MiniAppEntryUi,
    size: Dp,
) {
    Box(Modifier.size(size).clip(Radius.xl).background(miniAppTileBrush(entry.id)), contentAlignment = Alignment.Center) {
        val glyph = miniAppIcon(entry.iconKey)
        if (glyph != null) {
            Icon(glyph, null, Modifier.size(size / 2), tint = Color.White)
        } else {
            Text(miniAppTileInitial(entry), style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** One app as on a home screen: a touch opens it, a long one tells about it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MiniAppTile(
    entry: MiniAppEntryUi,
    modifier: Modifier,
    onOpen: () -> Unit,
    onAbout: () -> Unit,
) {
    val c = Cp.colors
    Column(
        modifier.clip(Radius.xl)
            .combinedClickable(role = Role.Button, onLongClickLabel = stringResource(R.string.apps_about), onLongClick = onAbout, onClick = onOpen)
            // The rounded corner would cut the first and last letters of a full line.
            .padding(horizontal = Space.sm, vertical = Space.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        MiniAppFace(entry, 68.dp)
        Text(
            entry.name,
            Modifier.padding(top = Space.xs),
            style = MaterialTheme.typography.titleSmall,
            color = c.labelPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.description.isNotEmpty()) {
            Text(
                entry.description,
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A line to say what one wants; the arrow appears once something is written. */
@Composable
internal fun WishField(
    text: String,
    onText: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    onSend: () -> Unit,
) {
    val c = Cp.colors
    val send = { if (text.isNotBlank()) onSend() }
    SayField(
        text,
        { onText(it.take(MAX_WISH)) },
        hint,
        modifier,
        keyboard = KeyboardOptions(imeAction = ImeAction.Send),
        actions = KeyboardActions(onSend = { send() }),
    ) {
        if (text.isNotBlank()) CpIconButton(CpIcons.ArrowUp, stringResource(R.string.chat_send), send, tint = c.onAccent, container = c.accent, visibleSize = 38.dp)
    }
}

private const val MAX_WISH = 1_000
