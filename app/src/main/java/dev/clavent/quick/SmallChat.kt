package dev.clavent.quick

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.ui.ChatRow
import dev.clavent.ui.chat.WorkCloud
import dev.clavent.ui.chat.WorkHead
import dev.clavent.ui.chat.WorkLine
import dev.clavent.ui.chat.WorkLines
import dev.clavent.ui.chat.workNow
import dev.clavent.ui.chat.workShape
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page

/**
 * The chat in its small size, over another app or the lock screen: one sheet for the bubble, the share sheet, the power
 * button and the wake word. A tap beside it closes it.
 */
@Composable
internal fun SmallChat(
    expanded: Boolean,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val blurred = blurBehind()
    val ground = Cp.colors.bgBase
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(remember { MutableInteractionSource() }, null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}.imePadding().navigationBarsPadding(),
            shape = Radius.sheet,
            color = if (blurred) ground.copy(alpha = blurredAlpha(Cp.colors.isDark)) else ground,
            contentColor = Cp.colors.labelPrimary,
        ) {
            Column(
                (if (blurred) Modifier else Modifier.page()).then(if (expanded) Modifier.fillMaxHeight(0.92f) else Modifier),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
                content = content,
            )
        }
    }
}

/** What the turn under way is doing, and whether it took a step yet. */
internal class SmallWork(
    val head: WorkHead,
    val started: Boolean,
    /** The last few things done, the same one in a row said once. */
    val lines: List<WorkLine> = emptyList(),
)

@Composable
internal fun rememberSmallWork(
    items: List<ChatItem>,
    waiting: Boolean,
): SmallWork =
    remember(items, waiting) {
        val steps = turnTools(items)
        val now = workNow(steps, emptyList(), waiting)
        val head = if (now.head == WorkHead.Thinking) runningCommand(items)?.let { WorkHead.Doing(it) } ?: now.head else now.head
        SmallWork(head, steps.isNotEmpty(), now.lines.takeLast(MOST_STEPS))
    }

/** What was said, the newest at the bottom, and one sentence for what happens now. */
@Composable
internal fun ColumnScope.SmallTalk(
    items: List<ChatItem>,
    busy: Boolean,
    expanded: Boolean,
    work: SmallWork,
) {
    // Only the conversation here: every step and command would push the reply out of this small sheet.
    val stopped = stringResource(R.string.chat_stopped)
    val visible = remember(items, expanded) { quickRows(items, stopped, if (expanded) MOST_LARGE else MOST_SMALL) }
    val list = rememberLazyListState()
    // To the very end, past a tall picture, and again when the keyboard or the "now" line changes the room.
    LaunchedEffect(visible.size, busy) {
        if (visible.isNotEmpty()) list.scrollToItem(visible.size - (if (busy) 0 else 1), Int.MAX_VALUE / 2)
    }
    LazyColumn(
        // fill=false: the list shrinks when the keyboard takes space, so the composer stays above it.
        Modifier.fillMaxWidth()
            .then(if (expanded) Modifier.weight(1f) else Modifier.weight(1f, fill = false).heightIn(max = 320.dp))
            .padding(horizontal = Space.md),
        state = list,
    ) {
        items(visible, key = { it.key }) { ChatRow(it) }
        // The reply being written says enough by itself.
        if (busy && visible.lastOrNull() !is ChatItem.Assistant) {
            item(key = "now") { SmallNow(work) }
        }
    }
}

/** The last steps in quiet lines and, under them, what happens now. */
@Composable
internal fun SmallNow(work: SmallWork) {
    Column(Modifier.fillMaxWidth().padding(top = Space.sm)) {
        WorkLines(0, work.lines)
        Row(
            Modifier.padding(top = if (work.lines.isEmpty()) 0.dp else Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            WorkCloud(workShape(work.head))
            QuickNow(quickSentence(work.head, work.started), Modifier.weight(1f))
        }
    }
}

/** On the lock screen only the question just asked and its answer are shown; the talk before it is the owner's. */
internal fun lockedRows(items: List<ChatItem>): List<ChatItem> = items.drop(items.indexOfLast { it is ChatItem.User }.coerceAtLeast(0))

private const val MOST_STEPS = 3
private const val MOST_SMALL = 8
private const val MOST_LARGE = 60
