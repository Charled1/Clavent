package dev.clavent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.BranchActions
import dev.clavent.chat.ChatItem
import dev.clavent.chat.Source
import dev.clavent.chat.displayPrompt
import dev.clavent.memory.decodeSuggestionArg
import dev.clavent.ui.chat.InterimRow
import dev.clavent.ui.chat.JobCard
import dev.clavent.ui.chat.LearnedNoticeRow
import dev.clavent.ui.chat.LiveJobCard
import dev.clavent.ui.chat.NextSteps
import dev.clavent.ui.chat.PendingSend
import dev.clavent.ui.chat.PlainNoticeRow
import dev.clavent.ui.chat.ReasoningRow
import dev.clavent.ui.chat.ResultFirst
import dev.clavent.ui.chat.TaskSummaryRow
import dev.clavent.ui.chat.ToolFilePreview
import dev.clavent.ui.chat.UserFiles
import dev.clavent.ui.chat.displayText
import dev.clavent.ui.chat.messageFiles
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline

/** Chevron that turns when its row opens; the turn runs in the draw phase. */
@Composable
private fun Disclosure(open: Boolean) {
    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.snap(), label = "disclosure")
    Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, tint = Cp.colors.labelCaption)
}

@Composable
fun ChatRow(
    item: ChatItem,
    onRetry: (() -> Unit)? = null,
    onEdit: ((String) -> Unit)? = null,
    onSaveChecklist: ((String) -> Unit)? = null,
    app: ClaventApp? = null,
    /** Opens the task editor with the message as a draft; null hides the menu item. */
    onSaveTask: ((String) -> Unit)? = null,
    /** D.13: what this user message offers for branching; null on other rows. */
    branch: BranchActions? = null,
    onBranchEdit: ((String, String) -> Unit)? = null,
    onBranchRetry: ((String, String) -> Unit)? = null,
    /** False while this reply is still being written: no folding, no buttons yet. */
    settled: Boolean = true,
    /** Sends a next-step button's text; null hides the buttons. */
    onSendText: ((String) -> Unit)? = null,
    /** Gece tasarımı A: takes back a waiting ("Sırada") message by its key; null leaves it as is. */
    onUnqueue: ((String) -> Unit)? = null,
    /** Tasarım 5 güven: the sources this turn used (only tool-using replies); a tap opens the trace. */
    sources: List<Source> = emptyList(),
    onOpenTrace: (() -> Unit)? = null,
) {
    when (item) {
        is ChatItem.User ->
            Box(Modifier.fillMaxWidth().padding(top = Space.md, bottom = Space.xs), contentAlignment = Alignment.CenterEnd) {
                // Long press: copy, or put the message back in the composer to change and send again.
                var menu by remember(item.key) { mutableStateOf(false) }
                val ctx = LocalContext.current
                val typed = remember(item.text) { typedText(item.text) }
                // A waiting message is an outline, not a filled bubble, until the engine takes it; a tap takes it back.
                val dash = Cp.colors.labelTertiary
                val waiting = item.queued
                Column(
                    Modifier.widthIn(
                        max = (LocalConfiguration.current.screenWidthDp * BUBBLE_SHARE).dp,
                    )
                        .clip(Radius.bubbleUser)
                        .then(if (waiting) Modifier.dashedOutline(dash) else Modifier.background(Cp.colors.bubble))
                        .combinedClickable(
                            onClick = { if (waiting) onUnqueue?.invoke(item.key) },
                            onClickLabel = if (waiting) stringResource(R.string.chat_queued_undo) else null,
                            onLongClick = { menu = true },
                            onLongClickLabel = stringResource(R.string.history_actions),
                        )
                        .padding(horizontal = Space.md, vertical = Space.md),
                ) {
                    val labels = untrustedLabels()
                    val said = remember(item.text, labels) { displayText(item.text, labels) }
                    val files = remember(item) { messageFiles(item.attachments, item.text) }
                    UserFiles(files)
                    if (said.isNotBlank()) {
                        Text(
                            said,
                            Modifier.padding(top = if (files.isEmpty()) 0.dp else Space.sm),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Cp.colors.labelPrimary,
                        )
                    }
                    // Tasarım 5 · düzenleme: the branch was opened with this edit; a tap shows what it replaced.
                    item.editedFrom?.let { old ->
                        var showOld by remember(item.key) { mutableStateOf(false) }
                        Text(
                            if (showOld) stringResource(R.string.chat_edited_old, typedText(old)) else stringResource(R.string.chat_edited),
                            Modifier.padding(top = Space.xs).clip(Radius.sm)
                                .clickable(role = Role.Button) { showOld = !showOld },
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.msg_copy)) }, onClick = {
                            menu = false
                            copyText(ctx, typed)
                        })
                        // M-5 / audit P0.2: the message opens the task editor as a draft; the user saves it there or not.
                        if (onSaveTask != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.msg_save_task)) },
                                onClick = {
                                    menu = false
                                    onSaveTask(typed)
                                },
                            )
                        }
                        val id = item.messageId
                        val busyHint: (@Composable () -> Unit)? =
                            if (branch?.enabled == false) {
                                { Text(stringResource(R.string.chat_branch_busy), style = MaterialTheme.typography.bodySmall) }
                            } else {
                                null
                            }
                        if (branch?.edit == true && id != null && onBranchEdit != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.msg_edit))
                                        busyHint?.invoke()
                                    }
                                },
                                enabled = branch.enabled,
                                onClick = {
                                    menu = false
                                    onBranchEdit(id, typed)
                                },
                            )
                        } else if (onEdit != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.msg_edit)) }, onClick = {
                                menu = false
                                onEdit(typed)
                            })
                        }
                        if (branch?.retry == true && id != null && onBranchRetry != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.chat_retry))
                                        busyHint?.invoke()
                                    }
                                },
                                enabled = branch.enabled,
                                onClick = {
                                    menu = false
                                    onBranchRetry(id, typed)
                                },
                            )
                        }
                    }
                    if (waiting) {
                        Text(
                            stringResource(R.string.chat_queued),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                    if (item.fast) {
                        Text(
                            stringResource(R.string.chat_fast),
                            style = MaterialTheme.typography.labelSmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                }
            }
        is ChatItem.Assistant -> {
            val ctx = LocalContext.current
            var menu by remember(item.key) { mutableStateOf(false) }
            Column(
                Modifier.fillMaxWidth().padding(vertical = Space.sm).combinedClickable(
                    onClick = {},
                    onLongClick = { menu = true },
                    onLongClickLabel = stringResource(R.string.history_actions),
                ),
            ) {
                // Design plan Faz 2: a long settled reply leads with its result; the rest folds under Details.
                // Item 1: an interim status text renders as a muted working note, never as the reply.
                val split =
                    remember(
                        item.text,
                        settled,
                        item.interim,
                    ) { if (settled && !item.interim) ResultFirst.split(item.text) else null }
                if (item.interim) {
                    InterimRow(item.key, item.text)
                } else if (split == null) {
                    SelectionContainer { MarkdownText(item.text) }
                } else {
                    var details by remember(item.key) { mutableStateOf(false) }
                    SelectionContainer {
                        MarkdownText(
                            split.first,
                            Modifier.fillMaxWidth().clip(Radius.lg).background(Cp.colors.accentSoft).padding(Space.md),
                        )
                    }
                    Text(
                        stringResource(if (details) R.string.reply_less else R.string.reply_details),
                        Modifier
                            .padding(top = Space.sm)
                            .clip(Radius.sm)
                            .clickable(role = Role.Button) { details = !details }
                            .padding(vertical = Space.xs),
                        style = MaterialTheme.typography.labelLarge,
                        color = Cp.colors.accent,
                    )
                    AnimatedVisibility(details) { SelectionContainer { MarkdownText(split.second, Modifier.padding(top = Space.sm)) } }
                }
                if (item.image != null || item.filePath != null) {
                    ToolFilePreview(item.image, item.filePath, item.fileMime)
                }
                if (settled && !item.interim && sources.isNotEmpty()) {
                    val sourceRow = stringResource(R.string.source_row)
                    Row(
                        Modifier.padding(top = Space.sm).clip(Radius.sm)
                            .then(
                                if (onOpenTrace != null) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClick = onOpenTrace,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(sourceRow, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelCaption)
                        sources.forEach { src ->
                            Text(
                                stringResource(src.label),
                                Modifier.clip(
                                    Radius.sm,
                                ).background(Cp.colors.bgModule).padding(horizontal = Space.sm, vertical = Space.xxs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Cp.colors.labelSecondary,
                            )
                        }
                    }
                }
                if (onSendText != null && !item.interim) {
                    val longReply = item.text.length > LONG_REPLY
                    val shorter = stringResource(R.string.chat_next_shorter)
                    val next =
                        remember(
                            item.text,
                            shorter,
                        ) {
                            NextSteps.from(item.text) +
                                if (longReply) listOf(shorter) else emptyList()
                        }
                    if (next.isNotEmpty()) {
                        val sendNow by rememberUpdatedState(onSendText)
                        val chipScope = rememberCoroutineScope()
                        val pendingSend =
                            remember(
                                item.key,
                            ) {
                                PendingSend(
                                    chipScope,
                                    PendingSend.WAIT_MS,
                                ) { sendNow(it) }
                            }
                        val waiting by pendingSend.pending.collectAsState()
                        Row(
                            Modifier.padding(top = Space.sm).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val w = waiting
                            if (w != null) {
                                Text(
                                    stringResource(R.string.chat_chip_sending, w),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Cp.colors.labelSecondary,
                                )
                                CpChip(stringResource(R.string.chat_chip_undo), onClick = { pendingSend.undo() }, active = false)
                            } else {
                                next.forEach { n -> CpChip(n, onClick = { pendingSend.tap(n) }, active = true) }
                            }
                        }
                    }
                }
                // Actions sit under the finished last reply only, so a long chat is not a wall of buttons.
                if (onRetry != null && !item.interim) MessageActions(item.text, onRetry)
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.msg_copy)) }, onClick = {
                        menu = false
                        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.app_name), item.text))
                    })
                    if (onSaveChecklist != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.msg_save_checklist)) }, onClick = {
                            menu = false
                            onSaveChecklist(item.text)
                        })
                    }
                }
            }
        }
        is ChatItem.Tool -> {
            // Dsh-style disclosure row: dot · tool · summary; tap to see the result.
            var open by remember(item.key) { mutableStateOf(false) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Radius.sm)
                    .clickable { open = !open }
                    .padding(vertical = Space.xs, horizontal = Space.xxs),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    StateDot(
                        when {
                            !item.done -> Cp.colors.info
                            item.isError -> Cp.colors.error
                            else -> Cp.colors.success
                        },
                    )
                    Text(item.name, style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelSecondary)
                    // A failed step says why right in the row; the full output is one tap away.
                    val line =
                        if (item.isError) {
                            item.result?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: item.summary
                        } else {
                            item.summary
                        }
                    Text(
                        line,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.isError) Cp.colors.error else Cp.colors.labelTertiary,
                        maxLines = 1,
                    )
                    Disclosure(open)
                }
                AnimatedVisibility(
                    open && (item.result != null || item.image != null || item.filePath != null),
                    enter = expandVertically(Motion.move()) + fadeIn(),
                    exit = shrinkVertically(Motion.move()) + fadeOut(),
                ) {
                    Column {
                        ToolFilePreview(item.image, item.filePath, item.fileMime)
                        Text(
                            remember(item.result) { item.result.orEmpty().take(2500) },
                            Modifier.padding(top = Space.sm).fillMaxWidth().clip(Radius.md).background(Cp.colors.codeBlock)
                                .hairline(Radius.md, Cp.colors.border).padding(Space.md),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = Cp.colors.labelSecondary,
                        )
                    }
                }
            }
        }
        is ChatItem.Reasoning -> ReasoningRow(item.key, item.text)
        is ChatItem.TaskSummary -> TaskSummaryRow(item)
        is ChatItem.Job ->
            if (app != null) {
                LiveJobCard(
                    app.chat,
                    item.info,
                )
            } else {
                JobCard(item.info)
            }
        is ChatItem.Notice ->
            // Learning suggestions carry their candidate in actionArg; other notices are plain text.
            if (decodeSuggestionArg(item.actionArg) != null && app != null) {
                LearnedNoticeRow(item) { save, beside -> app.chat.resolveLearned(item.key, save, beside) }
            } else {
                PlainNoticeRow(item)
            }
    }
}

/** Copy, share and ask-again for a reply. */
@Composable
private fun MessageActions(
    text: String,
    onRetry: () -> Unit,
) {
    val ctx = LocalContext.current
    Row(Modifier.padding(top = Space.xxs)) {
        CpIconButton(CpIcons.Copy, stringResource(R.string.msg_copy), onClick = {
            copyText(ctx, text)
        }, visibleSize = 32.dp, tint = Cp.colors.labelTertiary, haptic = true)
        CpIconButton(CpIcons.Share, stringResource(R.string.msg_share), onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
        }, visibleSize = 32.dp, tint = Cp.colors.labelTertiary)
        CpIconButton(
            CpIcons.Refresh,
            stringResource(R.string.msg_retry),
            onClick = onRetry,
            visibleSize = 32.dp,
            tint = Cp.colors.labelTertiary,
        )
    }
}

/** Tells Claude which app the user is looking at, for a turn asked over that app (bubble, quick chat). */
fun screenContextPrefix(app: String) =
    "[Bağlam: kullanıcı şu an $app uygulamasında. Bu turda screen_read/screen_capture onun ekranını okur; " +
        "arka planda bir uygulama açarsan araçlar o uygulamaya geçer.]\n"

/** What the user typed, without the app-context line the bubble and quick chat put in front of it. */
fun typedText(message: String): String = displayPrompt(message)

/** Puts [text] on the clipboard; Android 13+ shows its own confirmation, older versions get a toast. */
fun copyText(
    ctx: Context,
    text: String,
) {
    ctx.getSystemService(
        ClipboardManager::class.java,
    ).setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.app_name), text))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, R.string.msg_copied, Toast.LENGTH_SHORT).show()
}

/** Short names for untrusted blocks in a user bubble (see [displayText]). */
@Composable
private fun untrustedLabels(): (String) -> String {
    val notif = stringResource(R.string.untrusted_label_notifications)
    val screen = stringResource(R.string.untrusted_label_screen_memory)
    val sugg = stringResource(R.string.untrusted_label_suggestion)
    val other = stringResource(R.string.untrusted_label_other)
    return remember(notif, screen, sugg, other) {
        { source ->
            when (source) {
                "notifications" -> notif
                "screen-memory" -> screen
                "assistant-suggestion" -> sugg
                else -> other
            }
        }
    }
}

private const val LONG_REPLY = 600
