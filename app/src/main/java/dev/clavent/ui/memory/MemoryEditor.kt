package dev.clavent.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryRejection
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemory
import dev.clavent.memory.UserMemoryStore
import dev.clavent.memory.ridesAlong
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Space

/** The store's own editor; the caller keeps the source. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoryEditor(
    initial: UserMemory,
    onDismiss: () -> Unit,
    onSave: (MemoryKind, String, Boolean) -> MemorySaveResult,
) {
    var kind by remember(initial.id) { mutableStateOf(initial.kind) }
    var text by remember(initial.id) { mutableStateOf(initial.text) }
    var always by remember(initial.id) { mutableStateOf(ridesAlong(initial)) }
    var error by remember(initial.id) { mutableStateOf<MemoryRejection?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.explicit_edit)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    MemoryKind.entries.forEach { option ->
                        CpFilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = stringResource(kindLabel(option)),
                        )
                    }
                    CpFilterChip(
                        selected = always,
                        onClick = { always = !always },
                        label = stringResource(R.string.learning_always),
                        multi = true,
                    )
                }
                OutlinedTextField(
                    text,
                    { value ->
                        text = value.take(UserMemoryStore.MAX_TEXT_CHARS)
                        error = null
                    },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.explicit_text)) },
                    minLines = 4,
                    supportingText = {
                        Text(stringResource(R.string.explicit_chars, text.length, UserMemoryStore.MAX_TEXT_CHARS))
                    },
                )
                error?.let {
                    Text(
                        stringResource(rejectionLabel(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            CpButton(stringResource(R.string.dialog_save), {
                val result = onSave(kind, text, always)
                if (result is MemorySaveResult.Rejected) error = result.reason
            }, enabled = text.isNotBlank())
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}

internal fun rejectionLabel(reason: MemoryRejection): Int =
    when (reason) {
        MemoryRejection.EMPTY -> R.string.explicit_error_empty
        MemoryRejection.TOO_LONG -> R.string.explicit_error_long
        MemoryRejection.SECRET_LIKE -> R.string.explicit_error_secret
        MemoryRejection.ITEM_LIMIT -> R.string.explicit_error_items
        MemoryRejection.TOTAL_LIMIT -> R.string.explicit_error_total
        MemoryRejection.UNKNOWN_ID -> R.string.explicit_error_unknown
        MemoryRejection.STALE_WRITE -> R.string.explicit_error_stale
        MemoryRejection.UNREADABLE -> R.string.explicit_error_unreadable
    }

private fun kindLabel(kind: MemoryKind): Int =
    when (kind) {
        MemoryKind.FACT -> R.string.explicit_kind_fact
        MemoryKind.PREFERENCE -> R.string.explicit_kind_preference
    }
