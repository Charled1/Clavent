package dev.clavent.backup

import android.content.Context
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.ui.chat.formatFileSize
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private const val MIN_PASSWORD_LENGTH = 8

/**
 * Settings > Backup (ADR-0062, P0-03; layout Stitch 05): create and restore an encrypted backup
 * through the system file picker. The mockup's last-backup card, location picker and history rows
 * have no stored counterpart in the app and are omitted; everything shown is the real catalog
 * scope (databases, settings files, file roots) or the existing safety texts.
 */
@Composable
fun backupPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { BackupPageState() }
    val currentOpened by rememberUpdatedState(state.opened)
    DisposableEffect(Unit) { onDispose { currentOpened?.close() } }
    val createDocument = createLauncher(context, scope, state)
    val openDocument =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                state.pendingRestore = uri
                state.askingRestore = true
            }
        }
    BackupContent(
        state =
            BackupContentState(
                busy = state.busy,
                includeSecrets = state.includeSecrets,
                message = state.message,
            ),
        onToggleSecrets = { state.includeSecrets = it },
        onCreate = { state.askingCreate = true },
        onRestore = { openDocument.launch(arrayOf("*/*")) },
    )
    backupDialogs(state, scope) { createDocument.launch(suggestedName()) }
}

@Composable
private fun createLauncher(
    context: Context,
    scope: CoroutineScope,
    state: BackupPageState,
): ManagedActivityResultLauncher<String, Uri?> {
    val contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    return rememberLauncherForActivityResult(contract) { uri ->
        val password = state.createPassword
        val includeSecrets = state.includeSecrets
        state.createPassword = null
        if (uri == null || password == null) {
            password?.fill('\u0000')
        } else {
            state.busy = true
            scope.launch {
                state.message =
                    try {
                        val bytes = writeBackup(context, uri, password, includeSecrets)
                        (context.applicationContext as? ClaventApp)?.settings?.setLastBackupAt(System.currentTimeMillis())
                        context.getString(
                            R.string.backup_create_done,
                            formatFileSize(bytes, Locale.getDefault()),
                        )
                    } catch (e: BackupException) {
                        context.getString(errorText(e.failure))
                    } catch (e: IOException) {
                        DiagLog.log("backup", "create io failure " + e.javaClass.simpleName)
                        context.getString(R.string.backup_failed)
                    }
                state.busy = false
            }
        }
    }
}

@Composable
private fun backupDialogs(
    state: BackupPageState,
    scope: CoroutineScope,
    onCreateConfirmed: () -> Unit,
) {
    val context = LocalContext.current
    if (state.askingCreate) {
        backupPasswordDialog(
            title = stringResource(R.string.backup_password),
            confirm = stringResource(R.string.backup_create),
            askConfirm = true,
            onDismiss = { state.askingCreate = false },
            onConfirm = { password ->
                state.askingCreate = false
                state.createPassword = password
                onCreateConfirmed()
            },
        )
    }
    if (state.askingRestore) {
        backupPasswordDialog(
            title = stringResource(R.string.backup_password),
            confirm = stringResource(R.string.backup_restore),
            askConfirm = false,
            onDismiss = { state.askingRestore = false },
            onConfirm = { password -> openPickedBackup(context, scope, state, password) },
        )
    }
    state.opened?.let { backup ->
        restorePreviewDialog(
            backup = backup,
            onDismiss = {
                backup.close()
                state.opened = null
            },
            onConfirm = { restoreOpened(context, scope, state, backup) },
        )
    }
}

@Composable
private fun backupPasswordDialog(
    title: String,
    confirm: String,
    askConfirm: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CharArray) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                passwordField(password, { password = it }, stringResource(R.string.backup_password))
                if (askConfirm) {
                    passwordField(repeated, { repeated = it }, stringResource(R.string.backup_password_confirm))
                }
                Text(stringResource(R.string.backup_password_hint), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                error =
                    when {
                        password.length < MIN_PASSWORD_LENGTH -> R.string.backup_password_too_short
                        askConfirm && password != repeated -> R.string.backup_password_mismatch
                        else -> null
                    }
                if (error == null) onConfirm(password.toCharArray())
            }) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_cancel)) } },
    )
}

@Composable
private fun passwordField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun restorePreviewDialog(
    backup: OpenedBackup,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val manifest = backup.manifest
    val created =
        DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.DEFAULT, Locale.getDefault())
            .format(Date(manifest.createdAtEpochMs))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(stringResource(R.string.backup_preview_created, created))
                Text(stringResource(R.string.backup_preview_version, manifest.appVersion))
                Text(
                    stringResource(
                        R.string.backup_preview_databases,
                        manifest.databases.joinToString(", ") { it.name },
                    ),
                )
                Text(stringResource(R.string.backup_preview_contents, manifest.sharedPrefs.size, manifest.files.size))
                if ((manifest.portable?.healthRows ?: 0) > 0) {
                    Text(
                        stringResource(R.string.backup_preview_portable_health),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if ((manifest.portable?.secretCount ?: 0) > 0) {
                    Text(
                        stringResource(R.string.backup_preview_portable_secrets),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(stringResource(R.string.backup_restore_warn), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.backup_secrets_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.backup_restore)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_cancel)) } },
    )
}
