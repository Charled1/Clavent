package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantRecord
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.tools.screen.ScreenChange
import dev.clavent.ui.chat.OpenInterruptedTurn
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.delay

@Composable
fun WorkModeChip(app: ClaventApp) {
    val mode by app.settings.workMode.collectAsState()
    var open by remember { mutableStateOf(false) }
    val autonomous = mode == WorkMode.AUTONOMOUS
    Box {
        CpChip(
            stringResource(if (autonomous) R.string.work_mode_autonomous else R.string.work_mode_ask),
            onClick = { open = true },
            icon = CpIcons.Shield,
            active = autonomous,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WorkMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(if (option == WorkMode.AUTONOMOUS) R.string.work_mode_autonomous else R.string.work_mode_ask),
                        )
                    },
                    trailingIcon = { if (option == mode) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent) },
                    onClick = {
                        app.setWorkMode(option)
                        open = false
                    },
                )
            }
        }
    }
}

@Composable
fun PendingApprovals(
    approvals: ApprovalCenter,
    onAppAccess: AppAccessOpener? = null,
) {
    val pending by approvals.pending.collectAsState()
    SharedApproval(pending.firstOrNull(), approvals, onAppAccess = onAppAccess)
    val notice by approvals.notice.collectAsState()
    val shown = notice
    if (pending.isEmpty() && shown != null) {
        androidx.compose.runtime.key(shown.id) { ScreenChangedCard(shown, approvals) }
    }
    // ADR-0064 §8: an active scoped grant stays visible above the composer with one-tap revoke.
    if (pending.isEmpty()) {
        val actives by approvals.grantsStore.actives.collectAsState()
        actives.firstOrNull()?.let { rec -> grantChip(rec, approvals) }
    }
}

/** Milliseconds in a minute, for a grant's remaining time on the chip and the list. */
private const val GRANT_MINUTE_MS = 60_000L

/** The active-grant chip: app · remaining (or the person, when permanent) · revoke. */
@Composable
private fun grantChip(
    rec: GrantRecord,
    approvals: ApprovalCenter,
) {
    val left = rec.expiresAt?.let { ((it - System.currentTimeMillis()) / GRANT_MINUTE_MS).coerceAtLeast(0L) }
    val span =
        when {
            rec.expiresAt == null -> stringResource(R.string.grants_never)
            left != null && left < 1 -> stringResource(R.string.grants_remaining_min, 1)
            left != null -> stringResource(R.string.grants_remaining_min, left.toInt())
            else -> stringResource(R.string.grants_never)
        }
    val who = rec.targetLabel ?: rec.pkgLabel ?: rec.pkg
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            "$who · $span",
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(R.string.grants_revoke),
            Modifier.clip(Radius.sm).clickable(role = Role.Button) { approvals.grantsStore.revoke(rec.id) }
                .padding(horizontal = Space.sm, vertical = Space.xs),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.accentText,
        )
    }
}

/** The screen-changed notice: warn tone, the approval card's frame, gone after 20 s or on ✕. */
@Composable
private fun ScreenChangedCard(
    n: ApprovalCenter.Notice,
    approvals: ApprovalCenter,
) {
    val left = ApprovalCenter.NOTICE_MS - (System.currentTimeMillis() - n.at)
    LaunchedEffect(n.id) {
        if (left > 0) delay(left)
        approvals.clearNotice(n.id)
    }
    if (!ApprovalCenter.noticeVisible(n, System.currentTimeMillis())) return
    val tone = Cp.colors.warn
    val c = n.change
    val why =
        when (c.why) {
            ScreenChange.Why.OTHER_APP ->
                (c.appLabel ?: c.pkg)?.let { stringResource(R.string.screen_changed_other_app, it) }
                    ?: stringResource(R.string.screen_changed_other_app_unknown)
            ScreenChange.Why.GONE -> stringResource(R.string.screen_changed_gone)
            ScreenChange.Why.DIFFERENT -> stringResource(R.string.screen_changed_different)
        }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs).clip(Radius.lg)
            .panelFill().hairline(Radius.lg, tone.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(
                    stringResource(if (c.sending) R.string.screen_changed_title_send else R.string.screen_changed_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = tone,
                )
                Text(why, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
                Text(
                    stringResource(R.string.screen_changed_next),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
            val close = stringResource(R.string.screen_changed_close)
            Box(
                Modifier.size(32.dp).clip(Radius.md).clickable(role = Role.Button) { approvals.clearNotice(n.id) }
                    .semantics { contentDescription = close },
                contentAlignment = Alignment.Center,
            ) { Icon(CpIcons.Close, null, Modifier.size(16.dp), tint = Cp.colors.labelTertiary) }
        }
    }
}

internal fun approvalEffect(k: ApprovalKind): Int? =
    when (k) {
        ApprovalKind.MESSAGE -> R.string.approval_effect_message
        ApprovalKind.LOCK -> R.string.approval_effect_lock
        ApprovalKind.MONEY -> R.string.approval_effect_money
        else -> null
    }

/** ADR-0064 §3: the one scope line on the card, e.g. "WhatsApp · Send · Ayşe (+90 5** *** 42)". */
@Composable
internal fun grantScopeText(sc: TaskCalls.ApprovalScope): String {
    val parts = mutableListOf<String>()
    (sc.pkgLabel ?: sc.pkg).takeIf { it.isNotBlank() }?.let { parts += it }
    val action =
        when (sc.action) {
            "SEND" -> stringResource(R.string.access_send)
            "TAP" -> stringResource(R.string.access_tap)
            "READ" -> stringResource(R.string.access_read)
            else -> null
        }
    action?.let { parts += it }
    val target = listOfNotNull(sc.target?.label, sc.target?.masked?.let { "($it)" }).joinToString(" ")
    if (target.isNotBlank()) parts += target
    return parts.joinToString(" · ")
}

/** Design plan Faz 2: under the last message, what the decision model made of it and how long it took. */
@Composable
internal fun DecisionChip(
    app: ClaventApp,
    message: String,
) {
    OpenInterruptedTurn(app)
    val note by app.decisions.lastTurn.collectAsState()
    val n = note?.takeIf { it.message == message } ?: return
    val text =
        when {
            n.route != null -> stringResource(R.string.chip_job_route, n.route, n.ms.toInt())
            n.chatOnly -> stringResource(R.string.chip_chat, n.ms.toInt())
            n.pAction == null -> return
            n.pAction >= 0.5 -> stringResource(R.string.chip_job, n.ms.toInt())
            else -> stringResource(R.string.chip_unsure, n.ms.toInt())
        }
    Text(
        text,
        Modifier.fillMaxWidth().padding(bottom = Space.xs),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.accent,
        textAlign = TextAlign.End,
    )
}

/**
 * The top bar's mode pill (Stitch 01): a dot plus the mode label ("Sor modu" in ask mode), opening
 * the same ask/autonomous menu as the settings chip. The menu also controls full approval.
 */
@Composable
internal fun ChatModePill(app: ClaventApp) {
    val mode by app.settings.workMode.collectAsState()
    val full by app.approvals.fullActive.collectAsState()
    var open by remember { mutableStateOf(false) }
    val autonomous = mode == WorkMode.AUTONOMOUS
    Box {
        ApprovalChatModePill(
            label =
                stringResource(
                    when {
                        autonomous && full -> R.string.full_approval_label
                        autonomous -> R.string.work_mode_autonomous
                        else -> R.string.today_mode_ask
                    },
                ),
        ) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            WorkMode.entries.forEach { option ->
                val optionLabel =
                    stringResource(
                        if (option == WorkMode.AUTONOMOUS) {
                            R.string.work_mode_autonomous
                        } else {
                            R.string.work_mode_ask
                        },
                    )
                DropdownMenuItem(
                    text = { Text(optionLabel) },
                    trailingIcon = {
                        if (option == mode) {
                            Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent)
                        }
                    },
                    onClick = {
                        app.setWorkMode(option)
                        open = false
                    },
                )
            }
            if (autonomous) {
                FullApprovalMenuItem(app) { open = false }
            }
        }
    }
}

/** The full-approval toggle inside the mode menu; available only in Autonomous. Hardline still applies. */
@Composable
private fun FullApprovalMenuItem(
    app: ClaventApp,
    onClose: () -> Unit,
) {
    val full by app.approvals.fullActive.collectAsState()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.full_approval_label)) },
        trailingIcon = {
            if (full) Icon(CpIcons.Check, null, Modifier.size(18.dp), tint = Cp.colors.accent)
        },
        onClick = {
            app.approvals.setFull(!full)
            onClose()
        },
    )
    Text(
        stringResource(if (full) R.string.security_mode_full_desc else R.string.work_mode_autonomous_desc),
        Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
}
