package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.policy.Hardline
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.VAULT_FIELD_PREFIX
import dev.clavent.tools.screen.VAULT_PREFIX
import dev.clavent.tools.screen.forgetVaultFields
import dev.clavent.tools.screen.vaultFieldPackage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.unlock.UNLOCK_PIN
import java.text.DateFormat
import java.util.Date

/** Settings → Security → "Unlock the screen" (ADR-0042). The PIN is written once and never shown again. */
@Composable
fun ScreenUnlockSection(app: ClaventApp) {
    val title = stringResource(R.string.unlock_title)
    val enabled by app.settings.unlockEnabled.collectAsState()
    val last by app.settings.lastUnlock.collectAsState()
    val shizuku by ShizukuShell.state.collectAsState()
    var saved by remember { mutableStateOf(app.secrets.has(UNLOCK_PIN)) }
    var editing by remember { mutableStateOf(false) }
    PlainSection(title) {
        MoneyText(stringResource(R.string.unlock_desc))
        PlainSwitch(
            stringResource(R.string.unlock_switch),
            if (saved) null else stringResource(R.string.unlock_switch_needs_pin),
            enabled && saved,
            enabled = saved,
            onChange = app.settings::setUnlockEnabled,
        )
        if (saved && !editing) {
            MoneyLine(stringResource(R.string.unlock_saved), last = true)
            PlainActs {
                MoneyGo(stringResource(R.string.unlock_change), Modifier) { editing = true }
                MoneyGo(stringResource(R.string.unlock_delete), Modifier, Cp.colors.error) {
                    app.secrets.put(UNLOCK_PIN, null)
                    app.settings.setUnlockEnabled(false)
                    saved = false
                }
            }
        } else {
            SecretField(stringResource(R.string.unlock_pin_label), stringResource(R.string.unlock_save)) { value ->
                app.secrets.put(UNLOCK_PIN, value)
                saved = app.secrets.has(UNLOCK_PIN)
                editing = false
            }
        }
        // The PIN only goes in through accessibility; Shizuku alone cannot type it (ADR-0042).
        val boundNow by PhoneAccessibilityService.boundFlow.collectAsState()
        val a11yState =
            remember(boundNow) {
                dev.clavent.tools.screen.accessibilityState(PhoneAccessibilityService.enabledInSettings(), boundNow)
            }
        val a11y = a11yState == dev.clavent.tools.screen.AccessibilityState.BOUND
        val suspended = a11yState == dev.clavent.tools.screen.AccessibilityState.ENABLED_NOT_BOUND
        val ways = listOfNotNull(stringResource(R.string.unlock_way_a11y).takeIf { a11y }, "Shizuku".takeIf { shizuku == ShizukuState.READY })
        MoneyNote(
            when {
                a11y -> stringResource(R.string.unlock_ready, ways.joinToString())
                suspended -> stringResource(R.string.a11y_suspended)
                else -> stringResource(R.string.unlock_not_ready)
            },
        )
        androidx.compose.foundation.text.selection.SelectionContainer { MoneyNote(statusLine(last)) }
    }
}

@Composable
private fun statusLine(last: String?): String {
    val parts = last?.split("|", limit = 4)
    if (parts == null || parts.size < 3) return stringResource(R.string.unlock_status_never)
    val time = parts[0].toLongOrNull()?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) } ?: "?"
    return if (parts[1] == "ok") {
        stringResource(R.string.unlock_status_ok, time, parts[2])
    } else {
        stringResource(R.string.unlock_status_failed, time, parts[2]) +
            (parts.getOrNull(3)?.let { "\n" + stringResource(R.string.unlock_status_detail, it) } ?: "")
    }
}

/** A masked field with a save button; the value only leaves through [onSave] and the field is cleared. */
@Composable
private fun SecretField(
    label: String,
    save: String,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf("") }
    Row(
        Modifier.padding(top = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(label) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            modifier = Modifier.weight(1f),
        )
        DiagGo(save, enabled = value.isNotBlank()) {
            onSave(value)
            value = ""
        }
    }
}

/** Settings → Security → "App passwords" (ADR-0042). */
@Composable
fun AppPasswordsSection(app: ClaventApp) {
    val context = LocalContext.current
    val title = stringResource(R.string.vault_title)
    val exempt by app.settings.financeExempt.collectAsState()
    val apps = remember { InstalledApps(context) }
    var version by remember { mutableIntStateOf(0) }
    val saved = remember(version) { app.secrets.names(VAULT_PREFIX).map { it.removePrefix(VAULT_PREFIX) } }
    val fields = remember(version) { app.secrets.names(VAULT_FIELD_PREFIX).groupBy(::vaultFieldPackage) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    PlainSection(title) {
        MoneyText(stringResource(R.string.vault_desc))
        if (saved.isEmpty()) MoneyNote(stringResource(R.string.vault_empty))
        saved.forEach { pkg ->
            MoneyLine(apps.label(pkg) ?: pkg, pkg, last = true)
            // Unmarked fields the user allowed once; each can be forgotten so the next fill asks again.
            fields[pkg].orEmpty().forEach { key ->
                Row(Modifier.fillMaxWidth().padding(start = Space.lg), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.vault_field_row, key.substringAfter('|').substringAfter('/')),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelSecondary,
                    )
                    MoneyGo(stringResource(R.string.vault_field_remove), onClick = {
                        app.secrets.put(key, null)
                        version++
                    })
                }
            }
            PlainActs {
                MoneyGo(stringResource(R.string.vault_change), Modifier) { editing = pkg }
                MoneyGo(stringResource(R.string.vault_delete), Modifier, Cp.colors.error) {
                    app.secrets.put(VAULT_PREFIX + pkg, null)
                    forgetVaultFields(app.secrets, pkg)
                    version++
                }
            }
            HorizontalDivider(color = Cp.colors.border)
        }
        MoneyGo(stringResource(R.string.vault_add), Modifier) { picking = true }
    }
    if (picking) {
        val own = context.packageName
        // Off the main thread: listing apps reads every label.
        val candidates by androidx.compose.runtime.produceState(emptyList<InstalledApps.App>(), exempt) {
            value =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    apps.launchable().filter { it.packageName != own && !Hardline.isVaultBlocked(it.packageName, it.label, exempt) }
                }
        }
        AppPicker(candidates, onDismiss = { picking = false }) { pkg ->
            picking = false
            editing = pkg
        }
    }
    editing?.let { pkg ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.vault_password_label, apps.label(pkg) ?: pkg)) },
            text = {
                SecretField(stringResource(R.string.vault_password_label, apps.label(pkg) ?: pkg), stringResource(R.string.vault_save)) {
                    // Re-checked at save time: the picker list could be stale.
                    if (!Hardline.isVaultBlocked(pkg, apps.label(pkg), exempt)) app.secrets.put(VAULT_PREFIX + pkg, it)
                    version++
                    editing = null
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.vault_cancel)) } },
        )
    }
}

@Composable
private fun AppPicker(
    apps: List<InstalledApps.App>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vault_pick_title)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.vault_search)) }, singleLine = true)
                val shown = apps.filter { query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.packageName }) { a ->
                        Text(
                            a.label,
                            Modifier.fillMaxWidth().heightIn(min = Space.touch).clickable { onPick(a.packageName) }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.vault_cancel)) } },
    )
}
