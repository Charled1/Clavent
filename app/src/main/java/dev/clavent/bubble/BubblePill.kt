package dev.clavent.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.StepState
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline

/**
 * The slim running pill ("küçük hap"): status dot + the short current step + percent on one line, wrapping its
 * content beside the bubble. No task line, no buttons, no mic — tapping it (or the bubble) expands the panel.
 */
@Composable
internal fun BubbleRunningPill(
    ui: BubblePanelUi,
    actions: BubblePanelActions,
) {
    val c = Cp.colors
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val maxWidth =
        if (screenWidthDp > 0) {
            (screenWidthDp * PILL_MAX_WIDTH_FRACTION).dp
        } else {
            PILL_FALLBACK_MAX_WIDTH_DP.dp
        }
    Row(
        Modifier.widthIn(max = maxWidth).heightIn(min = PILL_MIN_HEIGHT_DP.dp).clip(CircleShape)
            .background(c.bgLayer1).hairline(CircleShape, c.borderStrong)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bubble_panel_expand)) {
                actions.onExpand()
            }
            .padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        StateDot(c.accent, 8.dp)
        Text(
            bubblePillLabel(ui.steps, ui.header),
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val percent = ui.percent
        if (percent != null) {
            val percentDesc = stringResource(R.string.bubble_panel_percent_desc, percent)
            Text(
                stringResource(R.string.bubble_panel_percent, percent),
                Modifier.semantics { contentDescription = percentDesc },
                style = MaterialTheme.typography.labelLarge,
                color = c.accentText,
            )
        }
    }
}

/**
 * The compact approval strip: dot + the short question + Deny/Allow on one line. It never auto-collapses while
 * the approval is pending; tapping the question expands the full approval panel (scope chip and detail there).
 */
@Composable
internal fun BubbleApprovalStrip(
    ui: BubblePanelUi,
    actions: BubblePanelActions,
) {
    val approval = ui.approval ?: return
    val c = Cp.colors
    val span = approval.options.firstOrNull() ?: GrantSpan.ONCE
    val allowRes =
        stringResource(if (approval.allowInApp) R.string.bubble_approve_in_app else R.string.approve_allow)
    Row(
        Modifier.heightIn(min = STRIP_MIN_HEIGHT_DP.dp).clip(CircleShape).background(c.warnSoft)
            .hairline(CircleShape, c.warn)
            .padding(start = Space.md, end = Space.sm, top = Space.xs, bottom = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(CpIcons.Clock, null, Modifier.size(18.dp), tint = c.warn)
        Text(
            bubbleEllipsize(approval.title),
            Modifier.weight(1f, fill = false)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bubble_panel_expand)) {
                    actions.onExpand()
                },
            style = MaterialTheme.typography.labelLarge,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        TextButton(
            onClick = { actions.onDeny(approval.id) },
            modifier = Modifier.heightIn(min = PILL_MIN_HEIGHT_DP.dp),
        ) {
            Text(
                stringResource(R.string.approve_deny),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
            )
        }
        Box(
            Modifier.heightIn(min = PILL_MIN_HEIGHT_DP.dp).clip(CircleShape).background(c.accent)
                .clickable(role = Role.Button, onClickLabel = allowRes) {
                    if (approval.allowInApp) actions.onApproveInApp() else actions.onApprove(approval.id, span)
                }
                .padding(horizontal = Space.md, vertical = Space.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                allowRes,
                style = MaterialTheme.typography.labelLarge,
                color = c.onAccent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Steps the panel renders: while an approval is pending every step stays reachable in the scrolling step list;
 * without one the panel is compact and shows only the current step (the active one, else the last) above the
 * fixed actions, so a working panel stays small however long the task's step list grows.
 */
fun bubbleVisibleSteps(
    steps: List<BubbleStepUi>,
    hasApproval: Boolean,
): List<BubbleStepUi> {
    if (hasApproval || steps.isEmpty()) return steps
    val current = steps.firstOrNull { it.state == StepState.ACTIVE } ?: steps.last()
    return listOf(current)
}

/** Character budget for the pill's step text and the approval strip's question ("küçük hap" stays one line). */
const val BUBBLE_PILL_MAX_CHARS = 22

/** The pill may cover at most this share of the screen width; it wraps its content inside that cap. */
private const val PILL_MAX_WIDTH_FRACTION = 0.6f

/** Pill width when the host configuration reports no screen width (a preview or an unusual window). */
private const val PILL_FALLBACK_MAX_WIDTH_DP = 240

/** Slim one-line height of the running pill and its approval-strip buttons. */
private const val PILL_MIN_HEIGHT_DP = 36

/** Strip height: one line taller than the pill buttons, still well under the bubble's own height. */
private const val STRIP_MIN_HEIGHT_DP = 44

/** Ellipsizes [text] to at most [maxChars] characters, the last one being the ellipsis itself. */
fun bubbleEllipsize(
    text: String,
    maxChars: Int = BUBBLE_PILL_MAX_CHARS,
): String =
    when {
        text.length <= maxChars -> text
        maxChars <= 1 -> text.take(maxChars)
        else -> text.take(maxChars - 1) + "…"
    }

/**
 * The pill's one line: the current step (the active one, else the last), ellipsized; without steps the status
 * part of the header ("Thinking…"), so the pill never repeats the whole "Task running · …" header.
 */
fun bubblePillLabel(
    steps: List<BubbleStepUi>,
    header: String,
): String {
    val current = bubbleVisibleSteps(steps, hasApproval = false).firstOrNull()
    val raw = current?.text ?: header.substringAfter(" · ", header).trim()
    return bubbleEllipsize(raw)
}
