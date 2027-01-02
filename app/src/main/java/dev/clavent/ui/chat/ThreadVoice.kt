package dev.clavent.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.live.liveHand
import dev.clavent.live.liveYou
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.flow.StateFlow

internal fun voiceDraftText(
    typed: String,
    heard: String?,
): String = if (heard.isNullOrBlank()) typed else (typed.trim() + " " + heard.trim()).trim()

/**
 * The composer while the chat is spoken: the words being said stand where the message will be, a wave shows that the voice
 * arrives, and three buttons: back to writing, talk or finish, and send or stop.
 */
@Composable
internal fun ThreadVoice(
    state: VoiceState,
    levels: StateFlow<Float>,
    draft: String,
    onKeyboard: () -> Unit,
    onMic: () -> Unit,
    /** Whether it stops (or sends), and what it does; null when there is nothing for it. */
    sendOrStop: Pair<Boolean, () -> Unit>?,
    caption: String? = null,
) {
    val listening = state == VoiceState.LISTENING
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (draft.isNotBlank()) {
            Text(
                draft,
                Modifier.align(Alignment.End).padding(start = Space.xxl).border(1.5.dp, c.accentText, Radius.bubbleUser).padding(Space.md),
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        VoiceWave(state, levels)
        Text(
            caption ?: stringResource(
                when {
                    listening -> R.string.thread_listening
                    state == VoiceState.SPEAKING -> R.string.cl_speaking
                    sendOrStop?.first == true -> R.string.cl_thinking
                    else -> R.string.thread_talk
                },
            ),
            Modifier.align(Alignment.CenterHorizontally).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            RoundButton(CpIcons.Keyboard, stringResource(R.string.voice_type), true, onKeyboard)
            TalkPill(listening, onMic, Modifier.weight(1f))
            sendOrStop?.let { (stops, go) ->
                RoundButton(
                    if (stops) CpIcons.Stop else CpIcons.ArrowUp,
                    stringResource(if (stops) R.string.chat_stop else R.string.chat_send),
                    stops || (draft.isNotBlank() && !listening),
                    go,
                )
            }
        }
    }
}

@Composable
private fun TalkPill(
    listening: Boolean,
    onMic: () -> Unit,
    modifier: Modifier,
) {
    val tint = if (listening) Cp.colors.labelPrimary else Cp.colors.onBrand
    Row(
        modifier.heightIn(min = BUTTON).clip(CircleShape).background(if (listening) Cp.colors.bgModule else Cp.colors.brand)
            .clickable(role = Role.Button, onClick = onMic).padding(horizontal = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.CenterHorizontally),
    ) {
        if (!listening) Icon(CpIcons.Mic, null, Modifier.size(20.dp), tint = tint)
        Text(stringResource(if (listening) R.string.live_end else R.string.voice_mic), style = MaterialTheme.typography.titleMedium, color = tint, maxLines = 1)
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) = Box(
    Modifier.size(BUTTON).clip(CircleShape).background(Cp.colors.bgModule).clickable(enabled, label, Role.Button, onClick),
    contentAlignment = Alignment.Center,
) { Icon(icon, label, Modifier.size(22.dp), tint = if (enabled) Cp.colors.labelPrimary else Cp.colors.labelTertiary) }

/** The last loudness values as bars, the newest at the right; a flat row of dots while nobody speaks. */
@Composable
private fun VoiceWave(
    state: VoiceState,
    levels: StateFlow<Float>,
) {
    var heard by remember { mutableStateOf(List(BARS) { 0f }) }
    val live = state == VoiceState.LISTENING || state == VoiceState.SPEAKING
    LaunchedEffect(live) {
        if (live) levels.collect { heard = heard.drop(1) + it.coerceIn(0f, 1f) } else heard = List(BARS) { 0f }
    }
    val colour =
        when (state) {
            VoiceState.LISTENING -> liveYou
            VoiceState.SPEAKING -> liveHand
            else -> Cp.colors.labelTertiary
        }
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val thick = 4.dp.toPx()
        heard.forEachIndexed { i, level ->
            val half = axis(level, 1, size.height / 2 - thick / 2 + 0.5f, 0.5f)
            val x = axis(i + 0.5f, BARS, size.width)
            drawLine(colour, Offset(x, center.y - half), Offset(x, center.y + half), thick, StrokeCap.Round)
        }
    }
}

private const val BARS = 34
private val BUTTON = 52.dp
