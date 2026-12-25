package dev.clavent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.budget.ui.*
import dev.clavent.mcp.*
import dev.clavent.ui.chat.StepVoice
import dev.clavent.ui.settings.*
import dev.clavent.ui.theme.*
import kotlinx.coroutines.*
import java.time.*

@Composable
internal fun ReachUndo(
    entries: List<UndoEntry>,
    results: List<BulkUndoItem>,
    now: ZonedDateTime,
    busy: Boolean,
    undo: (List<UndoEntry>) -> Unit,
) {
    val millis = now.toInstant().toEpochMilli()
    val live = entries.filter { entry -> undoMinutes(entry.at, millis) > 0 && results.none { it.token == entry.token } }
    if (live.isEmpty() && results.isEmpty()) return
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val picked = live.filter { it.token in selected }
    MoneySection(stringResource(R.string.reach_undo)) {
        live.forEach { entry ->
            val done = stringResource(StepVoice.of(entry.origin, "").did)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(entry.token in selected, { checked ->
                    selected = if (checked) selected + entry.token else selected - entry.token
                }, modifier = Modifier.semantics { contentDescription = done }, enabled = !busy)
                Column(Modifier.weight(1f)) {
                    Text(done, color = Cp.colors.labelPrimary)
                    val time = formatWhatDidITime(Instant.ofEpochMilli(entry.at), now.zone)
                    MoneyNote(stringResource(R.string.reach_left, time, undoMinutes(entry.at, millis)))
                }
            }
        }
        if (picked.isNotEmpty()) {
            MoneyNote(pluralStringResource(R.plurals.what_did_i_do_undo_count, picked.size, picked.size))
            MoneyGo(stringResource(R.string.what_did_i_do_undo_button), Modifier) { if (!busy) confirm = true }
        }
        results.forEach {
            val detail =
                if (it.undone) {
                    stringResource(R.string.what_did_i_do_undone)
                } else {
                    stringResource(R.string.what_did_i_do_undo_failed) + " " + it.detail
                }
            MoneyNote(stringResource(StepVoice.of(it.origin, "").did) + ": " + detail)
        }
        if (results.isNotEmpty()) {
            MoneyNote(
                pluralStringResource(
                    R.plurals.what_did_i_do_undo_summary,
                    results.size,
                    results.count { it.undone },
                    results.count { !it.undone },
                ),
            )
        }
    }
    if (confirm && picked.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(pluralStringResource(R.plurals.what_did_i_do_undo_confirm_title, picked.size, picked.size)) },
            text = { Text(stringResource(R.string.what_did_i_do_undo_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    selected = emptySet()
                    undo(picked)
                }) { Text(stringResource(R.string.what_did_i_do_undo_button)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}
