package dev.clavent.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.voice.VoiceState

internal fun voiceDraftText(
    typed: String,
    heard: String?,
): String = if (heard.isNullOrBlank()) typed else (typed.trim() + " " + heard.trim()).trim()

@Composable
internal fun ThreadVoice(
    state: VoiceState,
    levels: kotlinx.coroutines.flow.StateFlow<Float>,
    draft: String,
    onKeyboard: () -> Unit,
    onMic: () -> Unit,
    sendOrStop: Pair<Boolean, () -> Unit>,
) {
    val listening = state == VoiceState.LISTENING
    Column(
        Modifier.fillMaxWidth().padding(Space.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (draft.isNotBlank()) Text(draft, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            CpIconButton(
                CpIcons.Keyboard,
                stringResource(R.string.voice_type),
                onKeyboard,
                tint = Cp.colors.labelPrimary,
            )
            VoiceOrb(state, levels, onMic)
            CpIconButton(
                if (sendOrStop.first) CpIcons.Stop else CpIcons.ArrowUp,
                stringResource(if (sendOrStop.first) R.string.chat_stop else R.string.chat_send),
                sendOrStop.second,
                enabled = sendOrStop.first || (draft.isNotBlank() && !listening),
                tint = Cp.colors.accentText,
            )
        }
        Text(
            stringResource(
                when {
                    listening -> R.string.thread_listening
                    state == VoiceState.SPEAKING -> R.string.cl_speaking
                    sendOrStop.first -> R.string.cl_thinking
                    else -> R.string.thread_talk
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.labelSecondary,
        )
    }
}

@Composable
private fun VoiceOrb(
    state: VoiceState,
    levels: kotlinx.coroutines.flow.StateFlow<Float>,
    onMic: () -> Unit,
) {
    val listening = state == VoiceState.LISTENING
    val label = stringResource(if (listening) R.string.cl_finish else R.string.chat_voice)
    Box(
        Modifier.size(112.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onMic),
        contentAlignment = Alignment.Center,
    ) {
        val amplitude by levels.collectAsState()
        LiveCompanion(
            Modifier.size(104.dp),
            when {
                listening -> dev.clavent.assistant.VoiceOrbState.LISTENING
                state == VoiceState.SPEAKING -> dev.clavent.assistant.VoiceOrbState.SPEAKING
                else -> dev.clavent.assistant.VoiceOrbState.IDLE
            },
            amplitude,
        )
        if (listening) {
            Icon(CpIcons.Stop, label, Modifier.align(Alignment.BottomEnd).size(20.dp), tint = Cp.colors.labelPrimary)
        } else {
            Icon(CpIcons.Mic, label, Modifier.align(Alignment.BottomCenter).size(18.dp), tint = Cp.colors.accentText)
        }
    }
}
