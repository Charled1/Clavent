package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.apivault.androidApiVault
import dev.clavent.apivault.pendingService
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/**
 * Settings > API keys (ADR-0067 §10, Stitch 51): the built-in services and the user's own active
 * services with their real key/credits/status state, then the agent's pending proposals awaiting
 * approval. Only services that really exist are shown — the mockup's extra example service is not
 * shipped. The key is entered here, kept only in the vault's SecretStore entry, and the field is
 * cleared the moment it is saved; the list itself only ever shows the masked suffix.
 */
@Composable
fun ApiKeysPage(
    app: ClaventApp,
    resumed: Int,
) {
    val vault = remember(app) { androidApiVault(app, app.secrets) }
    var refresh by remember { mutableIntStateOf(0) }
    var editingKeyId by remember { mutableStateOf<String?>(null) }
    var keyDraft by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }
    var reviewId by remember { mutableStateOf<String?>(null) }
    val state = remember(resumed, refresh, vault) { apiKeysListState(vault) }
    val reviewing = remember(reviewId, refresh) { reviewId?.let { vault.pendingService(it) } }

    fun done() {
        refresh++
        manual = false
        reviewId = null
    }

    val editActions =
        ApiKeyEditActions(
            onDraftChange = { keyDraft = it },
            onEdit = { id ->
                editingKeyId = id
                keyDraft = ""
            },
            onSave = { id ->
                savedKeyOrNull(keyDraft)?.let { vault.setKey(id, it) }
                keyDraft = ""
                editingKeyId = null
                refresh++
            },
            onCancel = {
                keyDraft = ""
                editingKeyId = null
            },
        )
    val listActions =
        ApiKeysListActions({ deleteId = it }, { reviewId = it }, { manual = true })
    when {
        manual -> ApiServiceDefinitionPage(vault, manualFormState(), null, ::done)
        reviewing != null -> ApiServiceDefinitionPage(vault, formStateFrom(reviewing), reviewId, ::done)
        else ->
            ApiKeysListContent(
                state,
                ApiKeyEditState(editingId = editingKeyId, draft = keyDraft),
                editActions,
                listActions,
            )
    }

    deleteId?.let { id ->
        ApiDeleteDialog(
            onDismiss = { deleteId = null },
            onConfirm = {
                vault.deleteService(id)
                if (editingKeyId == id) {
                    editingKeyId = null
                    keyDraft = ""
                }
                deleteId = null
                refresh++
            },
        )
    }
}

@Composable
internal fun ApiKeysListContent(
    state: ApiKeysListState,
    editState: ApiKeyEditState,
    editActions: ApiKeyEditActions,
    listActions: ApiKeysListActions,
) {
    Column {
        MoneyHeadline(if (state.isEmpty) stringResource(R.string.api_keys_none) else keysSaid(keysStanding(state)))
        MoneyText(stringResource(R.string.api_keys_footer))
        if (state.builtIn.isNotEmpty()) {
            PlainSection(stringResource(R.string.api_keys_builtin_header)) {
                state.builtIn.forEach { ApiServiceLine(it, editState, editActions, listActions.onDeleteService) }
            }
        }
        if (state.yours.isNotEmpty()) {
            PlainSection(stringResource(R.string.api_keys_your_header)) {
                state.yours.forEach { ApiServiceLine(it, editState, editActions, listActions.onDeleteService) }
            }
        }
        if (state.pending.isNotEmpty()) {
            PlainSection(stringResource(R.string.api_keys_agent_header), stringResource(R.string.api_keys_agent_note)) {
                state.pending.forEach { pending -> ApiPendingLine(pending) { listActions.onViewPending(pending.id) } }
            }
        }
        MoneyGo(stringResource(R.string.api_keys_add_service), Modifier.padding(top = Space.md), onClick = listActions.onAddService)
    }
}

/** The page's sentence: how many services are ready, lack a key, are in trouble or wait for a yes. */
@Composable
private fun keysSaid(now: KeysStanding): String =
    listOf(
        R.plurals.rights_keys_ready to now.ready,
        R.plurals.rights_keys_missing to now.missing,
        R.plurals.rights_keys_trouble to now.trouble,
        R.plurals.rights_keys_pending to now.pending,
    ).filter { it.second > 0 }.map { (text, n) -> pluralStringResource(text, n, n) }.joinToString(" ")

/** One service: where it is, how it stands, its masked key, and what can be done with it. */
@Composable
internal fun ApiServiceLine(
    service: ApiServiceUiState,
    editState: ApiKeyEditState,
    editActions: ApiKeyEditActions,
    onDeleteService: (String) -> Unit,
) {
    val c = Cp.colors
    val editing = editState.editingId == service.id
    val usage = service.dailyLimit?.let { stringResource(R.string.api_keys_daily_usage, service.dailyCount, it) }
    val trouble = service.pill.isTrouble()
    Column(Modifier.fillMaxWidth()) {
        MoneyLine(
            service.name,
            listOfNotNull(service.host, stringResource(service.pill.label).takeUnless { trouble }, usage).joinToString(" · "),
            action = if (service.keyless || editing) null else stringResource(if (service.keyPresent) R.string.api_keys_change_key else R.string.api_keys_add_key),
            onAction = { editActions.onEdit(service.id) },
            last = true,
        )
        if (trouble) {
            Text(stringResource(service.pill.label), style = MaterialTheme.typography.bodyMedium, color = c.warn)
        }
        service.creditsRemaining?.let { left ->
            val total = service.creditsTotal
            MoneyNote(
                stringResource(R.string.api_keys_credits_remaining) + ": " +
                    if (total != null) stringResource(R.string.api_keys_credits_value, left, total) else left.toString(),
            )
        }
        if (service.keyless) MoneyNote(stringResource(R.string.api_keys_keyless_note))
        if (editing) {
            ApiKeyEditor(editState.draft, editActions.onDraftChange, onSaveKey = { editActions.onSave(service.id) }, onCancelKey = editActions.onCancel)
        } else if (service.keyPresent || service.keyless) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (service.keyless) "" else maskedKey(service.keySuffix),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = c.labelSecondary,
                )
                MoneyGo(stringResource(R.string.api_keys_delete), color = c.error) { onDeleteService(service.id) }
            }
        }
    }
    HorizontalDivider(color = c.border)
}

@Composable
internal fun ApiKeyEditor(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSaveKey: () -> Unit,
    onCancelKey: () -> Unit,
) {
    OutlinedTextField(
        value = draft,
        onValueChange = onDraftChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.api_keys_key_label)) },
        visualTransformation = PasswordVisualTransformation(),
    )
    MoneyNote(stringResource(R.string.api_keys_key_note))
    PlainActs {
        MoneyGo(stringResource(R.string.save), Modifier, onClick = onSaveKey)
        MoneyGo(stringResource(R.string.dialog_cancel), Modifier, Cp.colors.labelSecondary, onCancelKey)
    }
}

/** The delete confirmation: the service, its key and its counters go together (ADR-0067 §6). */
@Composable
internal fun ApiDeleteDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.api_keys_delete_title)) },
        text = { Text(stringResource(R.string.api_keys_delete_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.api_keys_delete), color = Cp.colors.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
