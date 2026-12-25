package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.policy.AccessLevel
import dev.clavent.policy.AppAccess
import dev.clavent.policy.AppAccessStore
import dev.clavent.policy.AppAction
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalWhy
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill

/** Opens Settings › App access from chat (null where that navigation is unavailable). */
internal typealias AppAccessOpener = () -> Unit

/**
 * Stitch 34 ("Neden soruldu?"): the approval card plus, under it, why the card was asked and what
 * each mode would have done. The card itself is unchanged ([ApprovalSheet] above); every line here
 * comes from data the ask already carries — the tool's kind and outward/must-ask stamps on
 * [ApprovalCenter.Pending], the stored per-app rule for the scope's app, the current mode and the
 * quiet window ([ApprovalWhy] composes the deciding policy pieces for the table). The card stays
 * docked above the composer (2026-12-06) so the conversation remains readable while it waits, one
 * approval at a time; the screen-changed notice after a yes follows it as before.
 */
@Composable
internal fun ApprovalCard(
    p: ApprovalCenter.Pending,
    approvals: ApprovalCenter,
    onAppAccess: AppAccessOpener? = null,
) {
    var whyOpen by remember(p.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        ApprovalSheet(p, approvals)
        // Stitch 01: the why body folds behind its centred link; Stitch 34 is what opens from it.
        ApprovalWhyLink { whyOpen = !whyOpen }
        if (whyOpen) ApprovalWhySection(p, approvals, onAppAccess)
    }
}

@Composable
private fun ApprovalWhySection(
    p: ApprovalCenter.Pending,
    approvals: ApprovalCenter,
    onAppAccess: AppAccessOpener?,
) {
    val kind = ApprovalLook.kind(p.tool)
    val full by approvals.fullActive.collectAsState()
    // Same reading as approvalModeIndex: autonomous + full override is the full row.
    val modeIndex =
        when {
            approvals.autoActive && full -> 2
            approvals.autoActive -> 1
            else -> 0
        }
    val store = AppAccessStore.shared(LocalContext.current)
    val rules by store.rules.collectAsState()
    val scope = p.scope
    val action = scope?.action?.let { runCatching { AppAction.valueOf(it) }.getOrNull() }
    val rule = scope?.pkg?.takeIf { it.isNotBlank() }?.let { rules[it] }
    val level =
        if (rule != null && action != null) {
            AppAccess.level(rule, action, System.currentTimeMillis(), AppAccessStore.SESSION)
        } else {
            null
        }
    val quietActive = approvals.quiet.remainingMs() > 0L
    val model =
        remember(p.id, modeIndex, level, quietActive) {
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = p.tool,
                    kind = kind,
                    outward = p.outward,
                    mustAsk = p.mustAsk,
                    appLabel = (scope?.pkgLabel ?: scope?.pkg)?.takeIf { rule != null && it.isNotBlank() },
                    appLevel = level,
                    modeIndex = modeIndex,
                    quietActive = quietActive,
                ),
            )
        }
    ApprovalWhyContent(model, if (onAppAccess != null && !scope?.pkg.isNullOrBlank()) onAppAccess else null)
}

/** The why body without the card chrome, so screenshot tests can show it directly. */
@Composable
internal fun ApprovalWhyContent(
    model: ApprovalWhy.Model,
    onAppAccess: AppAccessOpener?,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(
            stringResource(R.string.approval_why_title),
            style = MaterialTheme.typography.titleSmall,
            color = c.labelPrimary,
        )
        model.lines.forEach { line -> WhyLineRow(line) }
        Text(
            stringResource(R.string.approval_why_modes_title),
            style = MaterialTheme.typography.titleSmall,
            color = c.labelPrimary,
        )
        ModeTable(model.rows)
        onAppAccess?.let { open ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                    .clickable(role = Role.Button, onClick = open),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.approval_why_change_app),
                    style = MaterialTheme.typography.labelLarge,
                    color = c.accentText,
                )
            }
        }
        Text(
            stringResource(R.string.approval_why_hardline),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun WhyLineRow(line: ApprovalWhy.Line) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().clip(Radius.xl).background(c.bgModule).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(whyLineIcon(line.fact), null, Modifier.size(Space.xl), tint = c.accentText)
        Text(
            whyLineText(line),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
        )
    }
}

private fun whyLineIcon(fact: ApprovalWhy.Fact): ImageVector =
    when (fact) {
        ApprovalWhy.Fact.EFFECT -> CpIcons.OpenInNew
        ApprovalWhy.Fact.APP_SETTING -> CpIcons.Sliders
        ApprovalWhy.Fact.MODE -> CpIcons.Shield
        ApprovalWhy.Fact.QUIET_IGNORED -> CpIcons.Bell
    }

@Composable
private fun whyLineText(line: ApprovalWhy.Line): String {
    return when (line.fact) {
        ApprovalWhy.Fact.EFFECT -> effectText(line)
        ApprovalWhy.Fact.APP_SETTING ->
            stringResource(
                R.string.approval_why_app_setting,
                line.appLabel.orEmpty(),
                stringResource(
                    when (line.level) {
                        AccessLevel.ALLOW -> R.string.access_allow
                        AccessLevel.OFF -> R.string.access_off
                        else -> R.string.access_ask
                    },
                ),
            )
        ApprovalWhy.Fact.MODE ->
            stringResource(
                R.string.approval_why_mode,
                stringResource(
                    when (line.modeIndex) {
                        1 -> R.string.work_mode_autonomous
                        2 -> R.string.full_approval_label
                        else -> R.string.work_mode_ask
                    },
                ),
                stringResource(
                    when (line.modeIndex) {
                        1 -> R.string.approval_why_mode_auto_note
                        2 -> R.string.approval_why_mode_full_note
                        else -> R.string.approval_why_mode_ask_note
                    },
                ),
            )
        ApprovalWhy.Fact.QUIET_IGNORED -> stringResource(R.string.approval_why_quiet_ignored)
    }
}

@Composable
private fun effectText(line: ApprovalWhy.Line): String {
    val effect = line.kind?.let { approvalEffect(it) }
    return when {
        effect != null && line.outward -> stringResource(R.string.approval_why_outward, stringResource(effect))
        effect != null -> stringResource(effect)
        else -> stringResource(R.string.approval_why_outward_plain)
    }
}

@Composable
private fun ModeTable(rows: List<ApprovalWhy.ModeRow>) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().clip(Radius.xl).panelFill().hairline(Radius.xl, c.border),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                stringResource(R.string.approval_why_col_mode),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = c.labelSecondary,
            )
            Text(
                stringResource(R.string.approval_why_col_outcome),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = c.labelSecondary,
            )
        }
        rows.forEach { row ->
            HorizontalDivider(color = c.border)
            ModeTableRow(row)
        }
    }
}

@Composable
private fun ModeTableRow(row: ApprovalWhy.ModeRow) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth()
            .background(if (row.current) c.accentSoft else Color.Transparent)
            .padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (row.current) StateDot(c.accentText, 6.dp)
            Text(
                stringResource(
                    when (row.mode) {
                        ApprovalWhy.Mode.ASK -> R.string.work_mode_ask
                        ApprovalWhy.Mode.AUTONOMOUS -> R.string.work_mode_autonomous
                        ApprovalWhy.Mode.FULL -> R.string.full_approval_label
                        ApprovalWhy.Mode.QUIET_WINDOW -> R.string.security_quiet_window
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (row.current) c.accentText else c.labelPrimary,
            )
        }
        Text(
            stringResource(
                when (row.outcome) {
                    ApprovalWhy.Outcome.CARD -> R.string.approval_why_outcome_card
                    ApprovalWhy.Outcome.SILENT -> R.string.approval_why_outcome_silent
                    ApprovalWhy.Outcome.QUIET -> R.string.approval_why_outcome_quiet
                },
            ),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (row.current) c.accentText else c.labelSecondary,
        )
    }
}
