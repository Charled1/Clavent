package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.R
import dev.clavent.mcp.BulkUndo
import dev.clavent.mcp.BulkUndoItem
import dev.clavent.mcp.UndoEntry
import dev.clavent.policy.MoneyActions
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.ZoneId

/**
 * Why an audit action carries no bulk-undo checkbox: a sent message or call already left the phone, money moved
 * for real, or nothing was ever changed. Reversible writes are not picked from audit rows (their undo tokens
 * never reach the log, ADR-0047); they come from the live ledger instead.
 */
internal enum class UndoBlock { MESSAGE_SENT, MONEY_MOVED, NOTHING_CHANGED }

private val SEND_WORDS = listOf("send", "reply", "sms", "call", "mail", "message")

/** The reason [action] cannot be undone, or null when the page shows no note. */
internal fun undoBlockOf(action: WhatDidIAction): UndoBlock? {
    val bare = action.tool.substringAfterLast("__").lowercase()
    return when {
        action.status == WhatDidIStatus.REFUSED -> UndoBlock.NOTHING_CHANGED
        // The free-line futures writer logs under the bare word "futures" for a completed order.
        MoneyActions.isMoney(action.tool) || bare == "futures" -> UndoBlock.MONEY_MOVED
        action.kind == ApprovalKind.MESSAGE && SEND_WORDS.any { it in bare } -> UndoBlock.MESSAGE_SENT
        action.status != WhatDidIStatus.ALLOWED -> UndoBlock.NOTHING_CHANGED
        else -> null
    }
}

/** Why this action has no undo checkbox; null for actions the note would only confuse. */
@Composable
internal fun undoBlockText(action: WhatDidIAction): String? =
    when (undoBlockOf(action)) {
        UndoBlock.MESSAGE_SENT -> stringResource(R.string.what_did_i_do_block_message)
        UndoBlock.MONEY_MOVED -> stringResource(R.string.what_did_i_do_block_money)
        UndoBlock.NOTHING_CHANGED -> stringResource(R.string.what_did_i_do_block_none)
        null -> null
    }

/** Everything the bulk-undo section needs, as one parameter so the page body stays readable. */
internal data class BulkUndoUiState(
    val entries: List<UndoEntry> = emptyList(),
    val selected: Set<String> = emptySet(),
    val results: Map<String, BulkUndoItem> = emptyMap(),
    val onToggle: (String) -> Unit = {},
    val onUndoSelected: () -> Unit = {},
)

/**
 * Bulk undo over the live ledger (ADR-0047): several reversible writes, picked by checkbox, undone in one go
 * through the same policy path. Irreversible actions never reach this list (see [BulkUndo.selectable]); each
 * attempted entry keeps its own verdict here.
 */
@Composable
internal fun BulkUndoSection(state: BulkUndoUiState) {
    val c = Cp.colors
    var confirm by remember { mutableStateOf(false) }
    StitchCard {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                stringResource(R.string.what_did_i_do_undo_title),
                style = MaterialTheme.typography.titleMedium,
                color = c.labelPrimary,
            )
            Text(
                stringResource(R.string.what_did_i_do_undo_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
            state.entries.forEach { entry -> BulkUndoRow(entry, state) }
            if (state.results.isNotEmpty()) {
                Text(
                    pluralStringResource(
                        R.plurals.what_did_i_do_undo_summary,
                        state.results.size,
                        state.results.values.count { it.undone },
                        state.results.values.count { !it.undone },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary,
                )
            }
            if (state.selected.isNotEmpty()) {
                Text(
                    pluralStringResource(R.plurals.what_did_i_do_undo_count, state.selected.size, state.selected.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = c.labelPrimary,
                )
            }
            CpButton(
                stringResource(R.string.what_did_i_do_undo_button),
                { confirm = true },
                Modifier.fillMaxWidth(),
                enabled = state.selected.isNotEmpty(),
            )
        }
    }
    if (confirm) {
        BulkUndoConfirm(
            count = state.selected.size,
            onConfirm = {
                confirm = false
                state.onUndoSelected()
            },
            onDismiss = { confirm = false },
        )
    }
}

/** One reversible write: checkbox, the tool that ran, when, and its own verdict once attempted. */
@Composable
private fun BulkUndoRow(
    entry: UndoEntry,
    state: BulkUndoUiState,
) {
    val c = Cp.colors
    val result = state.results[entry.token]
    val zone = remember { ZoneId.systemDefault() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = entry.token in state.selected,
            onCheckedChange = { state.onToggle(entry.token) },
            enabled = result == null,
        )
        Column(Modifier.weight(1f)) {
            Text(
                entry.origin.replace('_', ' '),
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatWhatDidITime(Instant.ofEpochMilli(entry.at), zone),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
            result?.let { item ->
                Text(
                    if (item.undone) {
                        stringResource(R.string.what_did_i_do_undone)
                    } else {
                        stringResource(R.string.what_did_i_do_undo_failed) + ": " + item.detail
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.undone) c.accentText else c.error,
                )
            }
        }
    }
}

/** The confirmation before several undos run at once; each undo still meets its own approval. */
@Composable
private fun BulkUndoConfirm(
    count: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.what_did_i_do_undo_confirm_title, count, count)) },
        text = { Text(stringResource(R.string.what_did_i_do_undo_confirm_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.what_did_i_do_undo_button)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
