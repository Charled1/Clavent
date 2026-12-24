package dev.clavent.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.chat.SkillImport
import dev.clavent.mcp.McpSkills
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

/** The sheet's live flags, bundled so the content stays under the parameter limit. */
internal data class SkillImportFlags(
    val busy: Boolean,
    val duplicateDraft: Boolean,
    val duplicateSkill: Boolean,
)

/** What the picker flow remembers between the system picker, the sheet and its dialogs. */
internal class SkillImportUiState {
    var preview by mutableStateOf<SkillImport.Preview?>(null)
    var sourceLabel by mutableStateOf("")
    var duplicateDraft by mutableStateOf(false)
    var duplicateSkill by mutableStateOf(false)
    var errorRes by mutableIntStateOf(0)
    var replaceAsk by mutableStateOf(false)
    var doneAsk by mutableStateOf(false)
}

/**
 * Stitch 44 entry: "Import skill" opens the system picker (Storage Access Framework, no permission).
 * The picked file is only read and parsed ([SkillImport]); the sheet shows the preview, and importing
 * saves a draft through the same store the proposed skills use — activation stays the user's later tap
 * on the drafts list, guarded by the existing replace confirmation. Viewing works while a turn runs;
 * the import itself is refused then, like every other skill change.
 */
@Composable
internal fun SkillImportHost(
    app: ClaventApp,
    busy: Boolean,
    onImported: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { SkillImportUiState() }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) handlePick(scope, app, context, uri, state)
        }
    val mimeTypes =
        remember {
            arrayOf("text/*", "application/zip", "application/x-zip-compressed", "application/octet-stream")
        }

    fun doImport(overwrite: Boolean) {
        val current = state.preview ?: return
        when (app.mcpSkills.importDraft(current, overwrite)) {
            McpSkills.ImportResult.SAVED -> {
                state.preview = null
                state.replaceAsk = false
                onImported()
                state.doneAsk = true
            }
            McpSkills.ImportResult.NEEDS_REPLACE -> state.replaceAsk = true
            McpSkills.ImportResult.REFUSED -> {
                state.preview = null
                state.errorRes = R.string.mcp_skills_failed
            }
        }
    }
    DiagGo(stringResource(R.string.skill_import), onClick = { picker.launch(mimeTypes) })
    state.preview?.let { current ->
        SkillImportSheet(
            preview = current,
            sourceLabel = state.sourceLabel,
            flags = SkillImportFlags(busy, state.duplicateDraft, state.duplicateSkill),
            onImport = { doImport(overwrite = false) },
            onDismiss = { state.preview = null },
        )
    }
    SkillImportDialogs(state, busy) { doImport(overwrite = true) }
}

@Composable
private fun SkillImportDialogs(
    state: SkillImportUiState,
    busy: Boolean,
    onOverwrite: () -> Unit,
) {
    if (state.replaceAsk) {
        AlertDialog(
            onDismissRequest = { state.replaceAsk = false },
            text = {
                Text(stringResource(R.string.skill_import_replace_draft, state.preview?.name.orEmpty()))
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = onOverwrite) {
                    Text(stringResource(R.string.skill_draft_replace_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { state.replaceAsk = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            },
        )
    }
    if (state.errorRes != 0) {
        AlertDialog(
            onDismissRequest = { state.errorRes = 0 },
            text = { Text(stringResource(state.errorRes)) },
            confirmButton = {
                TextButton(onClick = { state.errorRes = 0 }) { Text(stringResource(R.string.skill_import_done_ok)) }
            },
            dismissButton = {},
        )
    }
    if (state.doneAsk) {
        AlertDialog(
            onDismissRequest = { state.doneAsk = false },
            text = { Text(stringResource(R.string.skill_import_done)) },
            confirmButton = {
                TextButton(onClick = { state.doneAsk = false }) {
                    Text(stringResource(R.string.skill_import_done_ok))
                }
            },
            dismissButton = {},
        )
    }
}

/** The import sheet (Stitch 44): title, untrusted source line, warnings, full preview, actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SkillImportSheet(
    preview: SkillImport.Preview,
    sourceLabel: String,
    flags: SkillImportFlags,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SkillImportContent(preview, sourceLabel, flags, onImport, onDismiss)
    }
}

@Composable
internal fun SkillImportContent(
    preview: SkillImport.Preview,
    sourceLabel: String,
    flags: SkillImportFlags,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        SkillImportHeader(preview, sourceLabel)
        Text(preview.description, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        Text(
            stringResource(R.string.skill_draft_hash, preview.sha256),
            style = MaterialTheme.typography.labelSmall,
            color = Cp.colors.labelSecondary,
            fontFamily = FontFamily.Monospace,
        )
        SkillImportWarnings(preview, flags)
        SkillImportPreviewBox(preview)
        if (flags.busy) {
            Text(
                stringResource(R.string.mcp_skills_busy),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
        CpButton(
            stringResource(R.string.skill_import_confirm),
            onClick = onImport,
            modifier = Modifier.fillMaxWidth(),
            enabled = !flags.busy,
        )
        MoneyGo(stringResource(R.string.dialog_cancel), Modifier, Cp.colors.labelSecondary, onDismiss)
    }
}

@Composable
private fun SkillImportHeader(
    preview: SkillImport.Preview,
    sourceLabel: String,
) {
    val shown = sourceLabel.ifBlank { stringResource(R.string.skill_import_source_fallback) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                stringResource(R.string.skill_import_title_prefix),
                style = MaterialTheme.typography.titleLarge,
                color = Cp.colors.labelPrimary,
            )
            Text(
                preview.name,
                style = MaterialTheme.typography.titleLarge,
                color = Cp.colors.accentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Text(stringResource(R.string.skill_import_untrusted, shown), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
    }
}

@Composable
private fun SkillImportWarnings(
    preview: SkillImport.Preview,
    flags: SkillImportFlags,
) {
    if (preview.warnings.isEmpty() && !flags.duplicateDraft && !flags.duplicateSkill) return
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(R.string.skill_import_warnings),
            style = MaterialTheme.typography.titleSmall,
            color = Cp.colors.labelPrimary,
        )
        preview.warnings.forEach { warning ->
            val text =
                when (warning) {
                    SkillImport.Warning.SHELL_MENTION -> stringResource(R.string.skill_import_warn_shell)
                    SkillImport.Warning.NETWORK_MENTION -> stringResource(R.string.skill_import_warn_network)
                    SkillImport.Warning.IGNORED_FRONTMATTER ->
                        stringResource(R.string.skill_import_warn_ignored, preview.ignoredKeys.joinToString(", "))
                    SkillImport.Warning.DESCRIPTION_DERIVED -> stringResource(R.string.skill_import_warn_derived)
                    SkillImport.Warning.DESCRIPTION_TRUNCATED -> stringResource(R.string.skill_import_warn_truncated)
                }
            SkillImportWarningRow(text)
        }
        if (flags.duplicateDraft) {
            SkillImportWarningRow(stringResource(R.string.skill_import_warn_duplicate_draft))
        }
        if (flags.duplicateSkill) {
            SkillImportWarningRow(stringResource(R.string.skill_import_warn_duplicate_skill))
        }
    }
}

@Composable
private fun SkillImportWarningRow(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)

@Composable
private fun SkillImportPreviewBox(preview: SkillImport.Preview) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(stringResource(R.string.skill_import_preview), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        SkillCode(preview.rawText)
    }
}
