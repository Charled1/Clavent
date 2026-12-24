package dev.clavent.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
        // One sentence hands over to the next; at a large font it wraps between words instead of being cut.
        AnimatedContent(
            bubblePillLabel(ui.steps, ui.header),
            Modifier.weight(1f, fill = false),
            transitionSpec = { fadeIn(tween(FADE_MS)) togetherWith fadeOut(tween(FADE_MS / 2)) using SizeTransform(clip = false) { _, _ -> snap() } },
            contentAlignment = Alignment.CenterStart,
            label = "step",
        ) { text ->
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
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
            approval.short,
            Modifier.weight(1f, fill = false)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bubble_panel_expand)) {
                    actions.onExpand()
                },
            style = MaterialTheme.typography.labelLarge,
            color = c.labelPrimary,
            maxLines = 2,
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

/** The pill may cover at most this share of the screen width; it wraps its content inside that cap. */
private const val PILL_MAX_WIDTH_FRACTION = 0.72f

/** Pill width when the host configuration reports no screen width (a preview or an unusual window). */
private const val PILL_FALLBACK_MAX_WIDTH_DP = 280

private const val FADE_MS = 180

/** Slim one-line height of the running pill and its approval-strip buttons. */
private const val PILL_MIN_HEIGHT_DP = 36

/** Strip height: one line taller than the pill buttons, still well under the bubble's own height. */
private const val STRIP_MIN_HEIGHT_DP = 44

/** The pill's one sentence: the step under way, else the header; both are whole and short, so nothing is cut here. */
fun bubblePillLabel(
    steps: List<BubbleStepUi>,
    header: String,
): String = steps.lastOrNull { it.state == StepState.ACTIVE }?.text ?: header
