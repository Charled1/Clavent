package dev.clavent.ui.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.mcp.ToolRegistry
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.tools.miniapp.MINI_SOURCE
import dev.clavent.tools.miniapp.MiniAppStore
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun MiniAppRunner(
    entry: MiniAppEntryUi,
    onAbout: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val approvals = (context.applicationContext as ClaventApp).approvals
    val root = remember(entry) { File(context.filesDir, "apps/${entry.id}") }
    val bridge = remember(entry) { MiniAppBridge(entry.manifest, root) }
    val pending by approvals.pending.collectAsState()
    val request = pending.firstOrNull { it.miniApp === bridge.session }
    // A light app has app.mini and runs on Clavent's own engine; the older ones are web pages.
    val play =
        remember(bridge) {
            File(root, MINI_SOURCE).takeIf { it.isFile }?.let {
                MiniAppPlay(entry.id, it.readText(), MiniAppStore(root.parentFile!!, File(context.filesDir, "home/workspace/apps")).data, bridge::call)
            }
        }
    var failed by remember(entry) { mutableStateOf(false) }
    BackHandler {
        if (request == null) onClose() else approvals.resolve(request.id, false)
    }
    Column(Modifier.fillMaxSize().page()) {
        MiniAppFrame(entry, onAbout, onClose, Modifier.weight(1f)) {
            if (failed) {
                Text(stringResource(R.string.mini_error), Modifier.padding(Space.lg))
            } else if (play != null) {
                MiniAppPage(play, Modifier.fillMaxSize(), onError = { failed = true }, onClose)
            } else {
                MiniAppWeb(bridge, root, Modifier.fillMaxSize()) { failed = true }
            }
        }
        if (request != null) MiniAppDecision(entry.name, request, approvals)
    }
}

@Composable
private fun MiniAppDecision(
    name: String,
    request: ApprovalCenter.Pending,
    approvals: ApprovalCenter,
) {
    val activity = LocalActivity.current as? ComponentActivity
    val title = stringResource(R.string.approval_fingerprint_title)
    val scope = rememberCoroutineScope()
    val verify = ApprovalLook.needsBiometric(ApprovalLook.kind(request.tool))
    var checking by remember(request.id) { mutableStateOf(false) }
    MiniAppSheet(
        name,
        request,
        ToolRegistry.liveHandler?.riskOf(request.tool),
        enabled = !checking && (!verify || activity != null),
    ) { allow, always ->
        if (allow && always && !verify) {
            approvals.resolve(request.id, true, grantSpan = GrantSpan.ALWAYS)
        } else if (allow && verify && activity != null) {
            checking = true
            scope.launch {
                if (ConfirmGate.confirm(activity, title, request.title)) {
                    approvals.resolve(request.id, true, verified = true)
                }
                checking = false
            }
        } else {
            approvals.resolve(request.id, allow)
        }
    }
}

/** The bar is the app's own, so a mini app cannot pass itself off as a part of Clavent; under it the page has all the room. */
@Composable
internal fun MiniAppFrame(
    entry: MiniAppEntryUi,
    onAbout: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    Column(modifier.fillMaxWidth()) {
        CpTopBar(
            entry.name,
            subtitle = stringResource(R.string.mini_badge),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onClose, tint = c.labelPrimary) },
            actions = { CpIconButton(CpIcons.Info, stringResource(R.string.apps_about), onAbout, tint = c.labelSecondary) },
        )
        HorizontalDivider(color = c.border, thickness = Hairline)
        content()
    }
}
