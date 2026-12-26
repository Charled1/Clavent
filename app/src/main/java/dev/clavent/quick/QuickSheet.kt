package dev.clavent.quick

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.clavent.R
import dev.clavent.bubble.ScreenSheetHandle
import dev.clavent.chat.ChatItem
import dev.clavent.ui.chat.StepVoice
import dev.clavent.ui.chat.Voice
import dev.clavent.ui.chat.WorkHead
import dev.clavent.ui.chat.isCommand
import dev.clavent.ui.chat.spoken
import dev.clavent.ui.chat.visibleChatItems
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Space
import kotlin.math.abs

/**
 * What the small sheet shows of the open chat: what was said, and how a job ended. Steps and thoughts live in the app;
 * a stopped job says so once, with its count only when something was done.
 */
internal fun quickRows(
    items: List<ChatItem>,
    stopped: String,
    most: Int,
): List<ChatItem> {
    val talk = visibleChatItems(items).filterNot { it is ChatItem.Tool || it is ChatItem.Reasoning || it is ChatItem.Job || (it is ChatItem.Assistant && it.interim) }

    fun ChatItem?.stopNote() = this is ChatItem.Notice && text == stopped

    fun ChatItem?.stopLine() = this is ChatItem.TaskSummary && this.stopped
    return talk.filterIndexed { i, item ->
        when {
            item.stopLine() && (item as ChatItem.TaskSummary).done == 0 -> !talk.getOrNull(i + 1).stopNote()
            item.stopNote() -> talk.getOrNull(i - 1).let { !it.stopLine() || (it as ChatItem.TaskSummary).done == 0 }
            else -> true
        }
    }.takeLast(most)
}

/** A command that still runs behind the step that started it: then the work is that, not thinking. */
internal fun runningCommand(items: List<ChatItem>): Voice? =
    items.drop(items.indexOfLast { it is ChatItem.User && !it.queued } + 1).filterIsInstance<ChatItem.Job>().map { it.info }
        .lastOrNull { it.running && it.isCommand() }?.let { StepVoice.command(it.label) }

/** The steps of the turn under way: everything after the last message the engine took. */
internal fun turnTools(items: List<ChatItem>): List<ChatItem.Tool> =
    visibleChatItems(items).let { all -> all.drop(all.indexOfLast { it is ChatItem.User && !it.queued } + 1) }.filterIsInstance<ChatItem.Tool>()

internal data class QuickActions(
    val onSize: () -> Unit,
    val onClose: () -> Unit,
    /** Null while nothing runs. */
    val onStop: (() -> Unit)?,
    /** What stands behind ⋮: the words and what a tap does. */
    val more: List<Pair<Int, () -> Unit>> = emptyList(),
)

/** The sheet's head: Clavent's face and name, how long it has been at work, and Stop within reach while it works. */
@Composable
internal fun QuickHead(
    mood: BubbleMood,
    note: String?,
    expanded: Boolean,
    actions: QuickActions,
) {
    Column(Modifier.fillMaxWidth()) {
        val size = stringResource(if (expanded) R.string.quick_shrink else R.string.quick_expand)
        val now by rememberUpdatedState(expanded to actions.onSize)
        Box(
            Modifier.fillMaxWidth().heightIn(min = HANDLE)
                .clickable(onClickLabel = size, role = Role.Button, onClick = actions.onSize)
                .pointerInput(Unit) {
                    var pulled = 0f
                    detectVerticalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = {
                        // Up makes it larger, down smaller; a pull the way it already stands changes nothing.
                        if (abs(pulled) > viewConfiguration.touchSlop && (pulled < 0) != now.first) now.second()
                    }) { _, by -> pulled += by }
                },
            contentAlignment = Alignment.Center,
        ) { ScreenSheetHandle() }
        ChatHead(mood, note, actions)
    }
}

/** Clavent's face and name, a note under it, and what can be done with this chat. */
@Composable
internal fun ChatHead(
    mood: BubbleMood,
    note: String?,
    actions: QuickActions,
    extra: @Composable () -> Unit = {},
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(start = Space.page, end = Space.xs, bottom = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AndroidView({ ClaventMascotView(it) }, Modifier.size(44.dp), update = { it.mood = mood })
        Column(Modifier.weight(1f).padding(horizontal = Space.md)) {
            Text(
                stringResource(R.string.app_name),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        actions.onStop?.let { StopPill(it) }
        extra()
        if (actions.more.isNotEmpty()) MoreMenu(actions.more)
        CpIconButton(CpIcons.Close, stringResource(R.string.dialog_close), actions.onClose)
    }
}

@Composable
private fun StopPill(onStop: () -> Unit) {
    val label = stringResource(R.string.chat_stop)
    // With large letters the word would push the name out of the head.
    if (LocalConfiguration.current.fontScale >= WIDE_TEXT || LocalDensity.current.fontScale >= WIDE_TEXT) {
        CpIconButton(CpIcons.Stop, label, onStop, tint = Cp.colors.labelPrimary, container = Cp.colors.bgModule)
        return
    }
    Box(Modifier.heightIn(min = Space.touch).clickable(onClickLabel = label, role = Role.Button, onClick = onStop), contentAlignment = Alignment.Center) {
        Row(
            Modifier.clip(CircleShape).background(Cp.colors.bgModule).padding(horizontal = Space.md, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Icon(CpIcons.Stop, null, Modifier.size(16.dp), tint = Cp.colors.labelPrimary)
            Text(label, style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelPrimary, maxLines = 1)
        }
    }
}

@Composable
private fun MoreMenu(entries: List<Pair<Int, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        CpIconButton(CpIcons.MoreVertical, stringResource(R.string.quick_more), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { (label, go) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                    open = false
                    go()
                })
            }
        }
    }
}

/** The last line of the talk while it works: one sentence for what happens now, on a line of its own. */
@Composable
internal fun QuickNow(
    sentence: String,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(sentence, modifier.fillMaxWidth().padding(vertical = Space.sm), label = "quick-now", transitionSpec = {
        fadeIn(Motion.fade(Motion.FAST)) togetherWith fadeOut(Motion.fade(Motion.FAST))
    }) {
        Text(it, style = MaterialTheme.typography.titleMedium, color = Cp.colors.accentText, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** "Chrome uygulamasını açıyorum."; before the first step it is reading the message. */
@Composable
internal fun quickSentence(
    head: WorkHead,
    started: Boolean,
): String =
    when {
        head is WorkHead.Doing -> spoken(head.voice, now = true) + "."
        head == WorkHead.Waiting -> stringResource(R.string.say_waiting)
        started -> stringResource(R.string.say_thinking)
        else -> stringResource(R.string.quick_reading)
    }

internal fun quickMood(
    busy: Boolean,
    head: WorkHead,
): BubbleMood =
    when {
        !busy -> BubbleMood.IDLE
        head is WorkHead.Doing -> BubbleMood.WORKING
        head == WorkHead.Waiting -> BubbleMood.WAITING
        else -> BubbleMood.THINKING
    }

private val HANDLE = 28.dp
private const val WIDE_TEXT = 1.3f
