package dev.clavent.ui.settings

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor
import kotlinx.coroutines.launch

/** Shizuku: its live state with its one action, and while it runs the settings it can apply for the background. */
@Composable
internal fun ShizukuCard(packageName: String) {
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuShell.state.collectAsState()
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { ShizukuShell.refresh() }
    ShizukuLines(
        shizuku,
        report,
        onRequest = { ShizukuShell.requestPermission() },
        onRefresh = { ShizukuShell.refresh() },
        onKeepAlive = { scope.launch { report = ShizukuShell.applyKeepAlive(packageName) } },
    )
}

@Composable
internal fun ShizukuLines(
    state: ShizukuState,
    report: String?,
    onRequest: () -> Unit,
    onRefresh: () -> Unit,
    onKeepAlive: () -> Unit,
) {
    PlainState(
        stringResource(R.string.settings_privileged_backend_shizuku),
        stringResource(shizukuStatusRes(state)),
        warn = state != ShizukuState.READY,
        action =
            when (state) {
                ShizukuState.NO_PERMISSION -> stringResource(R.string.go_grant)
                ShizukuState.READY -> null
                else -> stringResource(R.string.diag_refresh)
            },
        onAction = if (state == ShizukuState.NO_PERMISSION) onRequest else onRefresh,
    )
    if (state != ShizukuState.READY) return
    PlainLine(
        stringResource(R.string.shizuku_keepalive),
        stringResource(R.string.shizuku_keepalive_hint),
        stringResource(R.string.control_apply),
        last = report != null,
        onClick = onKeepAlive,
    )
    if (report != null) {
        Text(
            report,
            Modifier.padding(bottom = Space.md),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = Cp.colors.labelSecondary,
        )
        HorizontalDivider(color = Cp.colors.border)
    }
}

private fun shizukuStatusRes(state: ShizukuState): Int =
    when (state) {
        ShizukuState.READY -> R.string.phone_shizuku_connected
        ShizukuState.NO_PERMISSION -> R.string.shizuku_no_permission
        ShizukuState.UNSUPPORTED -> R.string.shizuku_unsupported
        ShizukuState.NOT_RUNNING -> R.string.shizuku_not_running
    }

/** The own ADB backup link: pairing state and the pair action. */
@Composable
internal fun SelfAdbConnectionCard(
    state: SelfAdbState,
    enabled: Boolean,
    onPair: () -> Unit,
) = PlainState(
    stringResource(R.string.phone_self_title),
    stringResource(selfAdbCardStatusRes(state)),
    warn = state == SelfAdbState.FAILED,
    action = if (enabled && state != SelfAdbState.UNSUPPORTED) stringResource(R.string.phone_pair) else null,
    onAction = onPair,
)

private fun selfAdbCardStatusRes(state: SelfAdbState): Int =
    when (state) {
        SelfAdbState.UNSUPPORTED -> R.string.setup_selfadb_status_unsupported
        SelfAdbState.UNPAIRED -> R.string.setup_selfadb_status_unpaired
        SelfAdbState.PAIRING -> R.string.setup_selfadb_status_pairing
        SelfAdbState.PAIRED -> R.string.setup_selfadb_status_paired
        SelfAdbState.FAILED -> R.string.setup_selfadb_status_failed
    }

/** Whether Android granted this app usage-stats access (the check the usage tool and the atlas make). */
internal fun usageAccessGranted(context: Context): Boolean {
    val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
    return runCatching {
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)
}

@Composable
internal fun UsageAccessRow(resumed: Int) {
    val context = LocalContext.current
    val granted = remember(resumed) { usageAccessGranted(context) }
    PermissionLine(stringResource(R.string.phone_usage_access), stringResource(R.string.control_usage_desc), granted) {
        runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }
}

/** The fixed control order (CLAUDE.md rule 4): system API first, screen automation last. */
@Composable
internal fun LayerOrder() {
    val order = stringResource(R.string.phone_layer_order)
    MoneyText(order, Modifier.searchAnchor(order).padding(bottom = Space.md))
}
