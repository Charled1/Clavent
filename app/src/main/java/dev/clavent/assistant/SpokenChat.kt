package dev.clavent.assistant

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.ChatHead
import dev.clavent.quick.QuickActions
import dev.clavent.quick.SmallTalk
import dev.clavent.quick.SmallWork
import dev.clavent.ui.chat.LiveCompanion
import dev.clavent.ui.chat.ThreadVoice
import dev.clavent.ui.chat.VoiceOrbState
import dev.clavent.ui.chat.liveTouch
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.flow.StateFlow

/** What the spoken chat shows now. */
internal class SpokenView(
    val items: List<ChatItem>,
    val busy: Boolean,
    val work: SmallWork,
    val mood: BubbleMood,
    /** How long the job runs. */
    val clock: String?,
    val voice: VoiceState,
    val caption: String,
    /** The words being said now. */
    val heard: String,
    val aloud: Boolean,
    /** The background screen Clavent works on, when it may be shown. */
    val screen: Bitmap? = null,
    val displayId: Int? = null,
)

internal class SpokenActs(
    val onMic: () -> Unit,
    val onClose: () -> Unit,
    val onKeyboard: () -> Unit,
    val onAloud: () -> Unit,
    val onStop: () -> Unit,
    /** Goes on talking over other apps (ADR-0105). */
    val onLive: () -> Unit,
)

/**
 * The chat while it is spoken (design 15): the same talk, the same face and the same approval card as when it is written;
 * only the text field makes room for the voice.
 */
@Composable
internal fun SpokenChat(
    view: SpokenView,
    levels: StateFlow<Float>,
    acts: SpokenActs,
    approvals: @Composable () -> Unit,
) {
    Column(Modifier.statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        ChatHead(view.mood, view.clock, QuickActions({}, acts.onClose, null)) {
            CpIconButton(
                if (view.aloud) CpIcons.Volume else CpIcons.VolumeOff,
                stringResource(if (view.aloud) R.string.voice_mute_replies else R.string.voice_unmute_replies),
                acts.onAloud,
            )
        }
        if (view.items.none { it is ChatItem.User } && !view.busy) {
            Greeting(Modifier.weight(1f))
        } else {
            SmallTalk(view.items, view.busy, true, view.work)
        }
        view.screen?.let {
            Image(
                it.asImageBitmap(),
                stringResource(R.string.bg_live),
                Modifier.padding(Space.sm).heightIn(max = 240.dp).clip(Radius.lg).liveTouch(view.displayId, it).hairline(Radius.lg, Cp.colors.borderStrong),
                contentScale = ContentScale.Fit,
            )
        }
        approvals()
        if (!view.busy) CpChip(stringResource(R.string.live_open), acts.onLive, icon = CpIcons.Layers)
        ThreadVoice(
            view.voice,
            levels,
            view.heard,
            onKeyboard = acts.onKeyboard,
            onMic = acts.onMic,
            sendOrStop = if (view.busy) true to acts.onStop else null,
            caption = view.caption,
        )
    }
}

@Composable
private fun Greeting(modifier: Modifier) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.lg, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LiveCompanion(Modifier.size(168.dp), VoiceOrbState.IDLE)
        Text(stringResource(R.string.live_greeting), style = MaterialTheme.typography.headlineSmall, color = Cp.colors.labelPrimary)
    }
}
