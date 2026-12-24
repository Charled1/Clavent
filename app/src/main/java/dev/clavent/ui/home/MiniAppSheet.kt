package dev.clavent.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.mcp.Risk
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

@Composable
internal fun MiniAppSheet(
    name: String,
    request: ApprovalCenter.Pending,
    risk: Risk?,
    enabled: Boolean = true,
    // (allow, always): always is true only from the "always allow" button, which the policy gated.
    onDecision: (Boolean, Boolean) -> Unit,
) {
    val c = Cp.colors
    val shape = Radius.panel.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.bgLayer2, shape)
            .border(Hairline, c.borderStrong, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.page, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, Space.xs).background(c.borderStrong, CircleShape))
        val title = stringResource(R.string.mini_request, name)
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        MiniAppAction(request, risk)
        Text(stringResource(R.string.mini_hint), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        val verify = ApprovalLook.needsBiometric(ApprovalLook.kind(request.tool))
        CpButton(
            stringResource(if (verify) R.string.approval_fingerprint else R.string.mini_once),
            { onDecision(true, false) },
            Modifier.fillMaxWidth(),
            enabled = enabled,
        )
        val deny = stringResource(R.string.approve_deny)
        // Stitch 38: "always" sits beside deny and exists only when ApprovalCenter offered it for this
        // card (never money/lock, never a must-ask card); the policy re-checks eligibility on resolve.
        if (!verify && GrantSpan.ALWAYS in request.options) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(
                    stringResource(R.string.mini_always),
                    { onDecision(true, true) },
                    Modifier.weight(1f),
                    enabled = enabled,
                    primary = false,
                )
                CpButton(deny, { onDecision(false, false) }, Modifier.weight(1f), primary = false)
            }
        } else {
            CpButton(deny, { onDecision(false, false) }, Modifier.fillMaxWidth(), primary = false)
        }
    }
}

@Composable
private fun MiniAppAction(
    request: ApprovalCenter.Pending,
    risk: Risk?,
) {
    val c = Cp.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bgLayer1, Radius.xl)
            .border(Hairline, c.border, Radius.xl)
            .padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Box(Modifier.size(40.dp).background(c.accentSoft, Radius.lg), contentAlignment = Alignment.Center) {
            Icon(if (request.tool == "notify") CpIcons.Bell else CpIcons.Shield, null, tint = c.accentText)
        }
        Column {
            val level =
                when (risk) {
                    Risk.READ -> R.string.mini_read
                    Risk.WRITE -> R.string.mini_write
                    Risk.SENSITIVE -> R.string.mini_sensitive
                    else -> null
                }
            val label = request.title.removePrefix("Clavent: ")
            val action =
                if (level == null) {
                    request.title
                } else {
                    stringResource(R.string.mini_action, label, request.tool, stringResource(level))
                }
            Text(action, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
            if (request.detail.isNotBlank()) {
                Text(request.detail, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            }
        }
    }
}
