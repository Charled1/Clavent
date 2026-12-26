package dev.clavent.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.SendSlot
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine

internal class FieldActions(
    val onMic: () -> Unit,
    val onSend: () -> Unit,
    val onStopAndSend: () -> Unit,
    /** Holds the running task, or lets it go on. */
    val onPause: () -> Unit,
)

/**
 * The text field every chat shares: "+" ([lead]) on the left and one button on the right. The button is the microphone while
 * nothing is written and the send arrow as soon as something is; during a task it adds the words to that task.
 */
@Composable
internal fun ComposerField(
    text: String,
    onText: (String) -> Unit,
    slot: SendSlot,
    busy: Boolean,
    paused: Boolean,
    enabled: Boolean,
    focus: FocusRequester,
    actions: FieldActions,
    /** Something is attached but nothing is written: it can be sent as it is or spoken about. */
    speakToo: Boolean = false,
    lead: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().tourSpot(AppTour.Stop.WRITE).clip(FIELD).panelFill().panelLine(FIELD).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.padding(vertical = Space.xs).tourSpot(AppTour.Stop.ADD)) { lead() }
        TextField(
            value = text,
            onValueChange = onText,
            enabled = enabled,
            modifier = Modifier.weight(1f).focusRequester(focus),
            placeholder = {
                Text(
                    stringResource(if (busy) R.string.chat_hint_running else R.string.composer_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Cp.colors.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            maxLines = 6,
            textStyle = MaterialTheme.typography.bodyLarge,
            colors =
                TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
        )
        Row(Modifier.padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                // D.14: hold Clavent's next phone action; Resume continues the same call.
                CpIconButton(
                    if (paused) CpIcons.Play else CpIcons.Pause,
                    stringResource(if (paused) R.string.resume_action else R.string.pause_action),
                    actions.onPause,
                    haptic = true,
                )
            }
            if (speakToo) CpIconButton(CpIcons.Mic, stringResource(R.string.chat_voice), actions.onMic, enabled = enabled)
            AnimatedContent(slot, label = "mic-send", transitionSpec = {
                (fadeIn(Motion.fade(Motion.FAST)) + scaleIn(Motion.snap(), initialScale = 0.7f)) togetherWith fadeOut(Motion.fade(Motion.FAST))
            }) { shown -> MainButton(shown, enabled, actions) }
        }
    }
}

@Composable
private fun MainButton(
    slot: SendSlot,
    enabled: Boolean,
    actions: FieldActions,
) {
    val feel = LocalHapticFeedback.current
    val label =
        stringResource(
            when (slot) {
                SendSlot.MIC -> R.string.chat_voice
                SendSlot.SEND -> R.string.chat_send
                SendSlot.STEER -> R.string.chat_steer
            },
        )

    fun felt(go: () -> Unit): () -> Unit =
        {
            feel.performHapticFeedback(HapticFeedbackType.LongPress)
            go()
        }
    Box(
        Modifier.tourSpot(AppTour.Stop.TALK).size(Space.touch).clip(CircleShape).background(if (enabled) Cp.colors.brand else Cp.colors.bgModule).combinedClickable(
            enabled = enabled,
            role = Role.Button,
            onClickLabel = label,
            onClick = if (slot == SendSlot.MIC) actions.onMic else felt(actions.onSend),
            // Gece tasarımı A: a long press stops the task first and sends the words as a new one.
            onLongClickLabel = if (slot == SendSlot.STEER) stringResource(R.string.chat_stop_and_send) else null,
            onLongClick = if (slot == SendSlot.STEER) felt(actions.onStopAndSend) else null,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (slot == SendSlot.MIC) CpIcons.Mic else CpIcons.ArrowUp,
            label,
            Modifier.size(24.dp),
            tint = if (enabled) Cp.colors.onBrand else Cp.colors.labelTertiary,
        )
    }
}

private val FIELD get() = Radius.panel
