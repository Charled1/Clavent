package dev.clavent.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.checklist.Checklist
import dev.clavent.checklist.ChecklistDiffer
import dev.clavent.checklist.ChecklistDrafts
import dev.clavent.checklist.ChecklistEditDraft
import dev.clavent.checklist.ChecklistStore
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** Mika-style reusable checklists with encrypted local storage and version history. */
@Composable
fun ChecklistScreen(
    app: ClaventApp,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var onSpeech by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val voice =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { onSpeech?.invoke(it) }
            }
            onSpeech = null
        }
    val store = app.checklists
    val initial = remember { runCatching { store.all() } }
    var items by remember { mutableStateOf(initial.getOrNull().orEmpty()) }
    var loadError by remember { mutableStateOf(initial.isFailure) }
    var editing by remember { mutableStateOf<Checklist?>(null) }
    var history by remember { mutableStateOf<Checklist?>(null) }
    var useNext by remember { mutableStateOf<Checklist?>(null) }
    var deleting by remember { mutableStateOf<Checklist?>(null) }
    var pendingReply by remember { mutableStateOf(app.checklistDraft.take()) }
    // D.15: a Memory search hit opens its list here.
    LaunchedEffect(Unit) {
        val id = app.listOpen.take() ?: return@LaunchedEffect
        items.firstOrNull { it.id == id }?.let { editing = it }
    }
    var saveError by remember { mutableStateOf(false) }

    fun reload() {
        items = runCatching { store.all() }.also { loadError = it.isFailure }.getOrNull().orEmpty()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        pendingReply?.let { reply ->
            Group(stringResource(R.string.checklist_save_reply)) {
                CardNote(reply.take(REPLY_PREVIEW_CHARS), color = Cp.colors.labelSecondary)
                RowDivider()
                ActionRow(stringResource(R.string.checklist_save_new), divider = items.isNotEmpty()) {
                    val saved =
                        runCatching {
                            store.upsert(
                                reply.lineSequence().firstOrNull().orEmpty().take(100),
                                reply,
                                source = "reply",
                            )
                        }.isSuccess
                    if (saved) {
                        app.checklistDrafts.clear(null)
                        pendingReply = null
                        saveError = false
                        reload()
                    } else {
                        saveError = true
                    }
                }
                items.forEachIndexed { index, item ->
                    ActionRow(
                        stringResource(R.string.checklist_save_over, item.title),
                        icon = CpIcons.Refresh,
                        divider = index < items.lastIndex,
                    ) {
                        val saved =
                            runCatching {
                                store.upsert(item.title, reply, existingId = item.id, source = "reply", expectedUpdatedAt = item.updatedAt)
                            }.isSuccess
                        if (saved) {
                            app.checklistDrafts.clear(item.id)
                            pendingReply = null
                            saveError = false
                            reload()
                        } else {
                            saveError = true
                        }
                    }
                }
            }
        }

        if (loadError) PageNote(stringResource(R.string.checklist_corrupt), color = Cp.colors.error)
        if (saveError) PageNote(stringResource(if (items.size >= ChecklistStore.MAX_LISTS) R.string.checklist_full else R.string.checklist_stale), color = Cp.colors.error)

        ChecklistPreview(
            items,
            dictate = { receive ->
                onSpeech = receive
                voice.launch(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true),
                )
            },
            onNew = { editing = Checklist("", "", "", emptyList(), 0) },
            actions = { item ->
                ChecklistCardActions(
                    onEdit = { editing = item },
                    onUse = { useNext = item },
                    onHistory = { history = item },
                    onCopy = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(item.title, item.content))
                    },
                    onDelete = { deleting = item },
                )
            },
            save = { list, updated ->
                val draft = runCatching { app.checklistDrafts.load(list.id) }
                if (draft.isFailure || draft.getOrNull() != null) {
                    editing = list
                    false
                } else {
                    val saved =
                        runCatching {
                            store.upsert(list.title, updated, list.id, source = "manual", expectedUpdatedAt = list.updatedAt)
                        }.isSuccess
                    saveError = !saved
                    reload()
                    saved
                }
            },
        )
    }

    editing?.let { item ->
        ChecklistEditor(
            item,
            app.checklistDrafts,
            onDismiss = { editing = null },
            onSave = { title, content, expectedUpdatedAt ->
                val saved =
                    runCatching {
                        store.upsert(
                            title,
                            content,
                            existingId = item.id.ifBlank { null },
                            source = "manual",
                            expectedUpdatedAt = expectedUpdatedAt,
                        )
                    }.isSuccess
                if (saved) {
                    app.checklistDrafts.clear(item.id.ifBlank { null })
                    editing = null
                    saveError = false
                    loadError = false
                    reload()
                } else {
                    saveError = true
                }
                saved
            },
        )
    }

    history?.let { item ->
        FormPage(item.title, { history = null }) {
            item.versions.asReversed().forEachIndexed { index, version ->
                val originalIndex = item.versions.lastIndex - index
                val previous = item.versions.getOrNull(originalIndex - 1)?.content.orEmpty()
                val diff = ChecklistDiffer.diff(previous, version.content)
                MoneySection(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.savedAt))) {
                    diff.removed.forEach { Text("− $it", color = Cp.colors.error, style = MaterialTheme.typography.bodyLarge) }
                    diff.added.forEach { Text("+ $it", color = Cp.colors.success, style = MaterialTheme.typography.bodyLarge) }
                    if (diff.added.isEmpty() && diff.removed.isEmpty()) MoneyText(version.content)
                }
            }
        }
    }

    useNext?.let { item ->
        var instruction by remember(item.id) { mutableStateOf("") }
        FormPage(item.title, { useNext = null }) {
            FormField(stringResource(R.string.checklist_instruction), instruction, { instruction = it }, lines = 3, most = 10)
            FormDone(stringResource(R.string.checklist_use_confirm)) {
                store.useNext(item.id, instruction)?.let(app.chatDraft::offer)
                useNext = null
                onBack()
            }
        }
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(item.title) },
            text = { Text(stringResource(R.string.checklist_delete)) },
            confirmButton = {
                TextButton(onClick = {
                    app.checklistDrafts.clear(item.id)
                    store.delete(item.id)
                    deleting = null
                    reload()
                }) { Text(stringResource(R.string.remove), color = Cp.colors.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

/** What a list card can do; delete, copy and history live in its overflow menu. */
internal data class ChecklistCardActions(
    val onEdit: () -> Unit,
    val onUse: () -> Unit,
    val onHistory: () -> Unit,
    val onCopy: () -> Unit,
    val onDelete: () -> Unit,
)

@Composable
internal fun ChecklistMenu(actions: ChecklistCardActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        CpIconButton(CpIcons.MoreVertical, stringResource(R.string.checklist_menu), { open = true }, tint = Cp.colors.labelTertiary)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.lists_edit)) }, onClick = {
                open = false
                actions.onEdit()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.checklist_use_next)) }, onClick = {
                open = false
                actions.onUse()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.checklist_history)) }, onClick = {
                open = false
                actions.onHistory()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.checklist_copy)) }, onClick = {
                open = false
                actions.onCopy()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.remove), color = Cp.colors.error) }, onClick = {
                open = false
                actions.onDelete()
            })
        }
    }
}

private const val REPLY_PREVIEW_CHARS = 2_000

@Composable
private fun ChecklistEditor(
    item: Checklist,
    drafts: ChecklistDrafts,
    onDismiss: () -> Unit,
    onSave: (String, String, Long?) -> Boolean,
) {
    val existingId = item.id.ifBlank { null }
    val draft = remember(item.id) { runCatching { drafts.load(existingId) } }
    val restored = draft.getOrNull()
    var title by remember(item.id) { mutableStateOf(restored?.title ?: item.title) }
    var content by remember(item.id) { mutableStateOf(restored?.content ?: item.content) }
    val baseUpdatedAt = restored?.baseUpdatedAt ?: item.updatedAt.takeIf { existingId != null }
    val valid = title.isNotBlank() && content.isNotBlank() && draft.isSuccess

    fun persist() {
        if (draft.isSuccess) {
            drafts.save(ChecklistEditDraft(existingId, title, content, baseUpdatedAt, System.currentTimeMillis()))
        }
    }

    LaunchedEffect(title, content, item.id, baseUpdatedAt) {
        delay(300)
        persist()
    }

    fun dismiss() {
        persist()
        onDismiss()
    }

    FormPage(if (item.id.isBlank()) stringResource(R.string.checklist_new) else item.title, { dismiss() }) {
        if (draft.isFailure) {
            FormTrouble(stringResource(R.string.checklist_corrupt))
        } else {
            if (restored != null) MoneyNote(stringResource(R.string.checklist_draft_restored))
            FormField(stringResource(R.string.checklist_name), title, { title = it.take(ChecklistStore.MAX_TITLE) })
            FormField(
                stringResource(R.string.checklist_content),
                content,
                { content = it.take(ChecklistStore.MAX_CONTENT) },
                stringResource(R.string.checklist_content_hint),
                lines = 8,
                most = Int.MAX_VALUE,
            )
        }
        FormDone(stringResource(R.string.save), enabled = valid) { onSave(title.trim(), content.trim(), baseUpdatedAt) }
    }
}
