package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.withoutContext
import dev.clavent.memory.MemoryRecall
import dev.clavent.memory.UserMemory
import dev.clavent.memory.ridesAlong
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MARKER_SIZE = 11.5
private val repeatedBreaks = Regex("\\n+")

private fun String.isRecall(): Boolean = trimStart().startsWith(MemoryRecall.HEADER)

/** Filter only the UI projection. The original messages and tool events remain available to the model and trace. */
internal fun visibleChatItems(items: List<ChatItem>): List<ChatItem> =
    items.filterNot {
        it is ChatItem.Tool && (it.summary.isRecall() || it.result.orEmpty().isRecall())
    }

private fun ChatItem.User.recalledText(): String {
    val prompt = withoutContext(text.removePrefix("/plan "))
    if (!prompt.isRecall()) return ""
    return prompt.substringBefore("\n\n", "").removePrefix(MemoryRecall.HEADER).trimStart()
}

/** Use the exact injected block (including remote ranking), never a fresh search against the reply. */
internal fun replyMemories(
    items: List<ChatItem>,
    available: List<UserMemory>,
): Map<String, List<UserMemory>> {
    if (available.isEmpty()) return emptyMap()
    val byText = available.associateBy { it.text.replace(repeatedBreaks, "\n") }
    var selected = emptyList<UserMemory>()
    return buildMap {
        for (item in items) {
            when (item) {
                is ChatItem.User ->
                    selected =
                        item.recalledText().removePrefix("- ").split("\n- ")
                            .mapNotNull { byText[it] ?: byText[MemoryRecall.lineText(it)] }
                            .distinctBy { it.id }
                            // Memories that go with every message would mark every reply.
                            .let { used -> if (used.all(::ridesAlong)) emptyList() else used }
                is ChatItem.Assistant ->
                    if (!item.interim && selected.isNotEmpty()) put(item.key, selected)
                else -> Unit
            }
        }
    }
}

@Composable
internal fun rememberReplyMemories(
    app: ClaventApp,
    items: List<ChatItem>,
): Map<String, List<UserMemory>> {
    val users = remember(items) { items.filterIsInstance<ChatItem.User>() }
    val memories by produceState(emptyList<UserMemory>(), users) {
        value =
            if (users.any { it.recalledText().isNotEmpty() }) {
                withContext(Dispatchers.IO) { app.userMemory.all() }
            } else {
                emptyList()
            }
    }
    return remember(items, memories) { replyMemories(items, memories) }
}

@Composable
internal fun ReplyMemory(
    memories: List<UserMemory>,
    onOpen: (String) -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    val label = pluralStringResource(R.plurals.memories_used, memories.size, memories.size)
    TextButton(onClick = { show = true }) {
        Text(label, color = Cp.colors.labelTertiary, fontSize = MARKER_SIZE.sp)
    }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(label) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    memories.forEach { memory ->
                        TextButton(onClick = {
                            show = false
                            onOpen(memory.id)
                        }) { Text(memory.text) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.back)) } },
        )
    }
}
