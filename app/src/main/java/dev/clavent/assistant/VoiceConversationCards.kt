package dev.clavent.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons

@Composable
internal fun VoiceGrantChipRow(
    chip: VoiceGrantChipUi?,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    val grant = chip ?: return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NOTICE_TEXT_GAP_DP, vertical = NOTICE_TEXT_GAP_DP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CARD_GAP_SM_DP),
    ) {
        Text(
            text = grant.text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = colors.labelSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = grant.revokeLabel,
            modifier = Modifier
                .clip(RoundedCornerShape(NOTICE_CLOSE_RADIUS_DP))
                .clickable(role = Role.Button) { actions.onRevokeGrant() }
                .padding(horizontal = CARD_GAP_SM_DP, vertical = NOTICE_TEXT_GAP_DP),
            style = MaterialTheme.typography.labelMedium,
            color = colors.accentText,
        )
    }
}

private fun voiceSpanLabelRes(span: GrantSpan): Int =
    when (span) {
        GrantSpan.ONCE -> R.string.grant_scope_once
        GrantSpan.TASK -> R.string.grant_scope_task
        GrantSpan.HOUR -> R.string.grant_scope_hour
        GrantSpan.ALWAYS -> R.string.grant_scope_always
    }

@Composable
internal fun VoiceSpanDropdown(
    approval: VoiceApprovalUi,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    var spanMenuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(colors.bgLayer2)
                .clickable(role = Role.Button) { spanMenuOpen = true }
                .padding(horizontal = SPAN_PAD_X_DP, vertical = SPAN_PAD_Y_DP),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(SPAN_GAP_DP),
        ) {
            Text(
                text = stringResource(voiceSpanLabelRes(approval.selectedSpan)),
                style = MaterialTheme.typography.labelMedium,
                color = colors.labelPrimary,
            )
            Icon(
                imageVector = CpIcons.ChevronDown,
                contentDescription = null,
                modifier = Modifier.size(SPAN_ICON_DP),
                tint = colors.labelSecondary,
            )
        }
        DropdownMenu(expanded = spanMenuOpen, onDismissRequest = { spanMenuOpen = false }) {
            approval.options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(voiceSpanLabelRes(option))) },
                    onClick = {
                        actions.onApprovalSpanChange(option)
                        spanMenuOpen = false
                    },
                )
            }
        }
    }
}

@Composable
internal fun VoiceApprovalDetail(approval: VoiceApprovalUi) {
    val colors = Cp.colors
    var detailsOpen by remember { mutableStateOf(false) }
    Text(
        text = stringResource(if (detailsOpen) R.string.approval_details_hide else R.string.approval_details),
        modifier = Modifier
            .clip(RoundedCornerShape(NOTICE_CLOSE_RADIUS_DP))
            .clickable(role = Role.Button) { detailsOpen = !detailsOpen }
            .padding(vertical = NOTICE_TEXT_GAP_DP),
        style = MaterialTheme.typography.labelMedium,
        color = colors.accentText,
    )
    if (detailsOpen) {
        val data = ApprovalLook.looksLikeData(approval.detail)
        Text(
            text = approval.detail.take(DETAIL_MAX_CHARS),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = DETAIL_MAX_HEIGHT_DP)
                .clip(RoundedCornerShape(CARD_TEXT_GAP_DP))
                .background(colors.bgBase)
                .verticalScroll(rememberScrollState())
                .padding(CARD_TEXT_GAP_DP),
            style = if (data) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            color = colors.labelSecondary,
        )
    }
}

@Composable
internal fun VoiceApprovalActions(
    approval: VoiceApprovalUi,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    Column(verticalArrangement = Arrangement.spacedBy(CARD_TEXT_GAP_DP)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (approval.options.size > 1) VoiceSpanDropdown(approval, actions)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CARD_TEXT_GAP_DP),
            ) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .border(PILL_BORDER_DP, colors.borderStrong, RoundedCornerShape(999.dp))
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .clickable(role = Role.Button) { actions.onReject() },
                    color = colors.bgLayer1,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = approval.rejectLabel,
                        modifier = Modifier.padding(horizontal = SPAN_PAD_X_DP, vertical = SPAN_PAD_Y_DP),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.labelPrimary,
                    )
                }
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .semantics(mergeDescendants = true) { role = Role.Button }
                        .clickable(role = Role.Button) { actions.onApprove() },
                    color = colors.accent,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (approval.needsBiometric) R.string.approval_fingerprint else R.string.approve_allow,
                        ),
                        modifier = Modifier.padding(horizontal = APPROVE_PAD_X_DP, vertical = APPROVE_PAD_Y_DP),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onAccent,
                    )
                }
            }
        }
        if (approval.quietable) VoiceQuietRow(approval, actions)
    }
}

@Composable
internal fun VoiceQuietRow(
    approval: VoiceApprovalUi,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_TEXT_GAP_DP))
            .toggleable(approval.quietAfter, role = Role.Checkbox) { actions.onQuietChange(it) }
            .padding(vertical = NOTICE_TEXT_GAP_DP),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Checkbox(checked = approval.quietAfter, onCheckedChange = null)
        Spacer(modifier = Modifier.width(CARD_TEXT_GAP_DP))
        Text(
            text = stringResource(R.string.approval_quiet),
            style = MaterialTheme.typography.bodySmall,
            color = colors.labelSecondary,
        )
    }
}

@Composable
internal fun VoiceApprovalCard(
    approval: VoiceApprovalUi,
    actions: VoiceConversationActions,
) {
    val colors = Cp.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                APPROVAL_BORDER_DP,
                colors.warn.copy(alpha = APPROVAL_BORDER_ALPHA),
                RoundedCornerShape(CARD_RADIUS_DP),
            ),
        shape = RoundedCornerShape(CARD_RADIUS_DP),
        color = colors.bgLayer1,
    ) {
        Column(modifier = Modifier.padding(CARD_PAD_DP), verticalArrangement = Arrangement.spacedBy(CARD_TEXT_GAP_DP)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CARD_TEXT_GAP_DP),
            ) {
                Box(Modifier.size(PILL_DOT_DP).clip(CircleShape).background(colors.warn))
                Text(
                    text = stringResource(R.string.voice_approval_waiting),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.warn,
                )
                Spacer(modifier = Modifier.weight(1f))
                approval.timeLeftLabel?.let { label ->
                    Text(text = label, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                }
            }
            approval.timeLeftFraction?.let { fraction ->
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(COUNTDOWN_HEIGHT_DP),
                    color = colors.warn,
                    trackColor = colors.bgLayer2,
                )
            }
            if (approval.title.isNotBlank()) {
                Text(
                    text = approval.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.labelPrimary,
                    maxLines = APPROVAL_TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            approval.effectText?.let { effect ->
                Text(text = effect, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
            }
            approval.scopeLine?.let { scope ->
                Text(text = scope, style = MaterialTheme.typography.bodySmall, color = colors.labelTertiary)
            }
            if (approval.detail.isNotBlank()) VoiceApprovalDetail(approval)
            VoiceApprovalActions(approval, actions)
        }
    }
}
