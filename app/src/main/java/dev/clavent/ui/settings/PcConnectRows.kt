package dev.clavent.ui.settings

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.keepalive.TokenStore
import dev.clavent.ui.futures.ConfirmGate
import kotlinx.coroutines.launch

/**
 * The copies behind "Connect from a computer": those that carry the bearer
 * token (the token itself, the Claude Code command, the OpenCode config) run only after the
 * device-credential/biometric gate ([ConfirmGate]) succeeds, so a release build never needs
 * `adb shell run-as` to reach the token. The `adb forward` hint and the placeholder-token PC setup
 * snippet carry no secret and copy freely.
 */
@Composable
internal fun PcConnectRows(
    boundPort: Int?,
    tokenProvider: (() -> String)? = null,
    confirmCopy: (suspend () -> Boolean)? = null,
    copier: SensitiveClipboardCopier? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultCopier =
        remember(context) {
            SensitiveClipboardCopier(AndroidSensitiveClipboard(context), MainHandlerScheduler)
        }
    val resolvedCopier = copier ?: defaultCopier
    val activity = remember(context) { context.findActivity() }
    val confirmTitle = stringResource(R.string.pc_connect_confirm_title)
    val confirmDetail = stringResource(R.string.pc_connect_confirm_detail)
    val resolvedTokenProvider: () -> String = tokenProvider ?: { TokenStore.get(context) }
    val resolvedConfirm: suspend () -> Boolean =
        confirmCopy ?: {
            val host = activity
            host != null && ConfirmGate.confirm(host, confirmTitle, confirmDetail)
        }
    var confirming by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }

    fun copyGated(snippet: (String) -> String) {
        if (confirming) return
        confirming = true
        scope.launch {
            val confirmed = resolvedConfirm()
            confirming = false
            if (!confirmed) {
                message = R.string.pc_connect_auth_failed
                return@launch
            }
            resolvedCopier.copy(snippet(resolvedTokenProvider()))
            message = R.string.pc_connect_copied_sensitive
        }
    }

    PcConnectContent(
        boundPort = boundPort,
        enabled = !confirming,
        messageRes = message,
        actions =
            PcConnectActions(
                onCopyGated = { snippet -> copyGated(snippet) },
                onCopyAdbReverse = { port ->
                    resolvedCopier.copy(PcConnectSnippets.adbForwardCommand(port))
                    message = R.string.pc_connect_copied
                },
                onCopyPcSetup = { port ->
                    resolvedCopier.copy(PcConnectSnippets.pcSetup(port))
                    message = R.string.pc_connect_copied
                },
            ),
    )
}

/** The block's copy callbacks, bundled so the content stays under the parameter limit. */
private data class PcConnectActions(
    val onCopyGated: ((String) -> String) -> Unit,
    val onCopyAdbReverse: (Int) -> Unit,
    val onCopyPcSetup: (Int) -> Unit,
)

/**
 * The block's lines: the gated token copies, then the ungated `adb forward` hint with its copy
 * and the token-free PC setup copy (placeholder token, no secret to gate).
 */
@Composable
private fun PcConnectContent(
    boundPort: Int?,
    enabled: Boolean,
    messageRes: Int?,
    actions: PcConnectActions,
) {
    Column {
        if (boundPort == null) {
            MoneyNote(stringResource(R.string.pc_connect_server_off))
        } else {
            DiagGo(stringResource(R.string.pc_connect_copy_token), enabled = enabled, onClick = { actions.onCopyGated { token -> token } })
            DiagGo(
                stringResource(R.string.pc_connect_copy_claude),
                enabled = enabled,
                onClick = { actions.onCopyGated { token -> PcConnectSnippets.claudeCodeCommand(boundPort, token) } },
            )
            DiagGo(
                stringResource(R.string.pc_connect_copy_opencode),
                enabled = enabled,
                onClick = { actions.onCopyGated { token -> PcConnectSnippets.openCodeConfig(boundPort, token) } },
            )
            MoneyNote(stringResource(R.string.pc_connect_adb_forward_hint, boundPort))
            DiagGo(stringResource(R.string.pc_connect_copy_adb_forward), enabled = enabled, onClick = { actions.onCopyAdbReverse(boundPort) })
            DiagGo(stringResource(R.string.pc_connect_copy_pc_setup), enabled = enabled, onClick = { actions.onCopyPcSetup(boundPort) })
        }
        messageRes?.let { MoneyText(stringResource(it)) }
    }
}

/** The real clipboard: token-bearing text is marked sensitive (API 33+) so previews stay hidden. */
private class AndroidSensitiveClipboard(context: Context) : SensitiveClipboardPort {
    private val appContext = context.applicationContext
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val label = context.getString(R.string.app_name)

    override fun readText(): String? = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(appContext)?.toString()

    override fun writeSensitive(text: String) {
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            clip.description.extras = extras
        }
        clipboard?.setPrimaryClip(clip)
    }

    override fun clear() {
        clipboard?.clearPrimaryClip()
    }
}

/** Posts the timed clipboard clear onto the main looper, the thread clipboard writes belong to. */
private object MainHandlerScheduler : DelayedScheduler {
    private val handler = Handler(Looper.getMainLooper())

    override fun schedule(
        delayMs: Long,
        action: () -> Unit,
    ): ScheduledHandle {
        val runnable = Runnable(action)
        handler.postDelayed(runnable, delayMs)
        return ScheduledHandle { handler.removeCallbacks(runnable) }
    }
}

private tailrec fun Context.findActivity(): ComponentActivity? =
    when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
