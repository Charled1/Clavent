package dev.clavent.ui.home

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.mcp.ToolRegistry
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.toolNames
import kotlinx.coroutines.launch
import java.io.File

@Composable
internal fun MiniAppRunner(
    entry: MiniAppEntryUi,
    onAsk: (String) -> Unit,
    onDetails: () -> Unit,
    onClose: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val approvals = (context.applicationContext as ClaventApp).approvals
    val root = remember(entry) { File(context.filesDir, "apps/${entry.id}") }
    val bridge = remember(entry) { MiniAppBridge(entry.manifest, root) }
    val pending by approvals.pending.collectAsState()
    val request = pending.firstOrNull { it.miniApp === bridge.session }
    var failed by remember(entry) { mutableStateOf(false) }
    BackHandler {
        if (request == null) onClose() else approvals.resolve(request.id, false)
    }
    Column(Modifier.fillMaxSize().page()) {
        MiniAppFrame(entry, RunnerActions(onClose, onDetails, onAsk), Modifier.weight(1f)) {
            if (failed) {
                Text(stringResource(R.string.mini_error), Modifier.padding(Space.lg))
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
    val activity = androidx.activity.compose.LocalActivity.current as? ComponentActivity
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

@Composable
internal fun MiniAppFrame(
    entry: MiniAppEntryUi,
    actions: RunnerActions,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    Column(modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.sm)) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(Radius.panel)
                .panelFill()
                .border(Hairline, c.borderStrong, Radius.panel),
        ) {
            RunnerHeader(entry, actions)
            HorizontalDivider(color = c.borderStrong, thickness = Hairline)
            content()
        }
        Row(
            Modifier.padding(start = Space.xs, top = Space.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Icon(CpIcons.Shield, null, Modifier.size(Space.lg), tint = c.labelTertiary)
            val tools = toolNames(entry.manifest.tools, stringResource(R.string.apps_details_none))
            Text(
                stringResource(R.string.mini_tools, tools),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RunnerHeader(
    entry: MiniAppEntryUi,
    actions: RunnerActions,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).padding(start = Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).background(c.accentSoft, CircleShape), contentAlignment = Alignment.Center) {
            Icon(CpIcons.Layers, null, Modifier.size(Space.lg), tint = c.accentText)
        }
        Text(
            entry.name,
            Modifier.weight(1f).padding(horizontal = Space.sm),
            color = c.labelPrimary,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.mini_badge),
            Modifier
                .widthIn(max = 158.dp)
                .background(c.bgLayer2, CircleShape)
                .border(Hairline, c.borderStrong, CircleShape)
                .padding(horizontal = Space.sm, vertical = Space.xxs),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            color = c.labelSecondary,
        )
        MiniAppMenu(entry, actions.onDetails, actions.onAsk)
        CpIconButton(CpIcons.Close, stringResource(R.string.dialog_close), actions.onBack)
    }
}

internal data class RunnerActions(
    val onBack: () -> Unit,
    val onDetails: () -> Unit,
    val onAsk: (String) -> Unit,
)
