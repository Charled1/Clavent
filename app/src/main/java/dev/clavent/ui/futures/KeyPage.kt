package dev.clavent.ui.futures

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.futures.BinanceFutures
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.KeyStatus
import dev.clavent.futures.SecretShape
import dev.clavent.futures.secretShape
import dev.clavent.ui.FormDone
import dev.clavent.ui.FormField
import dev.clavent.ui.FormPage
import dev.clavent.ui.settings.DiagGo
import dev.clavent.ui.settings.PlainActs
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The key of one Binance environment: whether it is there, and the page where it is written, tried and deleted. */
@Composable
internal fun KeyDoor(
    env: FuturesEnv,
    settings: FuturesSettings,
    client: BinanceFutures,
    onChanged: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    // Read again after the page closes: the page is where it changes.
    val saved = remember(open) { settings.hasCredentials(env) }
    val title = stringResource(if (env == FuturesEnv.REAL) R.string.futures_keys else R.string.futures_demo_keys)
    PlainDoor(title, stringResource(if (saved) R.string.futures_key_status_saved else R.string.futures_key_status_none)) { open = true }
    if (open) {
        FormPage(title, { open = false }) {
            KeyForm(env, settings, { client.keyStatus(if (env == FuturesEnv.REAL) REAL_URL else DEMO_URL, it) }, onChanged)
        }
    }
}

/** [check] asks Binance about a key; it runs off the main thread. */
@Composable
internal fun KeyForm(
    env: FuturesEnv,
    settings: FuturesSettings,
    check: (Pair<String, String>) -> KeyStatus,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<KeyStatus?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(settings.hasCredentials(env)) }
    var askDelete by remember { mutableStateOf(false) }

    fun save() {
        scope.launch {
            val shape = secretShape(secret)
            val ok = withContext(Dispatchers.IO) { runCatching { settings.setKey(env, apiKey, secret) }.isSuccess }
            if (ok) {
                apiKey = ""
                secret = ""
                saved = true
                status = null
                onChanged()
            }
            // Saved either way; a secret that is not HMAC fails every request with -1022, so say so now.
            message =
                when {
                    !ok -> R.string.futures_key_invalid
                    shape == SecretShape.PRIVATE_KEY -> R.string.futures_secret_pem
                    shape == SecretShape.OTHER -> R.string.futures_secret_not_hmac
                    else -> R.string.futures_key_status_saved
                }
        }
    }

    fun verify() {
        val creds = settings.credentials(env) ?: return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { check(creds) }.getOrNull() }
            status = result
            message = result?.let(::keyCheckText) ?: R.string.futures_key_check_failed
            busy = false
        }
    }

    if (env == FuturesEnv.DEMO) MoneyText(stringResource(R.string.futures_demo_desc))
    if (saved) MoneyText(stringResource(R.string.futures_key_replace_hint))
    message?.let {
        Text(
            stringResource(it),
            Modifier.padding(top = Space.md),
            style = MaterialTheme.typography.bodyLarge,
            color = if (it in GOOD_NEWS) Cp.colors.labelPrimary else Cp.colors.error,
        )
    }
    if (status?.ipRestricted == true) MoneyNote(stringResource(R.string.futures_key_ip_locked), Modifier.padding(top = Space.sm))
    if (status?.let(::needsBinancePage) == true) OpenBinance(env)
    FormField(stringResource(R.string.futures_api_key), apiKey, { apiKey = it }, stringResource(R.string.futures_api_key_hint), secret = true)
    FormField(stringResource(R.string.futures_secret), secret, { secret = it }, stringResource(R.string.futures_secret_hint), secret = true)
    FormDone(stringResource(R.string.futures_save_key), enabled = !busy && apiKey.isNotBlank() && secret.isNotBlank(), onClick = ::save)
    if (saved) {
        PlainActs {
            DiagGo(stringResource(R.string.futures_verify_key), enabled = !busy, onClick = ::verify)
            DiagGo(stringResource(R.string.futures_key_delete), enabled = !busy, color = Cp.colors.error) { askDelete = true }
        }
    }
    if (askDelete) {
        DeleteKey({ askDelete = false }) {
            scope.launch {
                withContext(Dispatchers.IO) { settings.clearKey(env) }
                saved = false
                status = null
                message = R.string.futures_key_deleted
                onChanged()
            }
        }
    }
}

private val GOOD_NEWS = setOf(R.string.futures_key_ok, R.string.futures_key_deleted, R.string.futures_key_status_saved)

@Composable
private fun OpenBinance(env: FuturesEnv) {
    val context = LocalContext.current
    DiagGo(stringResource(R.string.futures_open_binance)) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apiManagementUrl(env))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    MoneyNote(stringResource(R.string.futures_open_binance_hint))
}

@Composable
private fun DeleteKey(
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text(stringResource(R.string.futures_key_delete_confirm)) },
    confirmButton = {
        TextButton(onClick = {
            onDismiss()
            onDelete()
        }) { Text(stringResource(R.string.futures_key_delete)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.futures_cancel)) } },
)
