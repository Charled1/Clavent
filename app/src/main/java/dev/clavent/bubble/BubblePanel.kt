package dev.clavent.bubble

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.StepState
import dev.clavent.policy.GrantSpan
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelLine

/** One row of the panel's step list, in the app's own words, and where it stands. */
data class BubbleStepUi(
    val text: String,
    val state: StepState,
)

/**
 * How much of the side window is showing (the "küçük hap" design): while a task runs only the slim [PILL]
 * (or the approval [APPROVAL_STRIP]) sits beside the bubble; tapping expands to the full panel, which
 * auto-collapses after a few idle seconds. [DONE] is the finished-reply notice on its existing timeout.
 */
enum class BubbleSideDisplay { NONE, PILL, APPROVAL_STRIP, EXPANDED, APPROVAL_EXPANDED, DONE }

/** The pending approval as the panel shows it; the scope spans are the ones the card may offer. */
data class BubbleApprovalUi(
    val id: Int,
    val title: String,
    val detail: String,
    val allowInApp: Boolean,
    val options: List<GrantSpan>,
    /** The question of the slim strip: what kind of thing is asked, without its content. */
    val short: String = title,
)

/**
 * Everything the expanded bubble card shows (Stitch 27): the header line, the progress percent, the step list,
 * the waiting approval and whether the stop-all action is offered. [compact] is the finished-reply card.
 */
data class BubblePanelUi(
    val header: String,
    val percent: Int?,
    val steps: List<BubbleStepUi>,
    val approval: BubbleApprovalUi?,
    val stoppable: Boolean,
    val compact: Boolean = false,
    val display: BubbleSideDisplay = BubbleSideDisplay.EXPANDED,
    /** The "ne gönderilecek" preview (A3) shown in the expanded panel while a look waits to send. */
    val screenPreview: ScreenSendPreviewUi? = null,
)

/** What the panel's controls do; the bubble host wires these to the same calls the old pill and card made. */
interface BubblePanelActions {
    val onHeader: () -> Unit
    val onStopAll: () -> Unit
    val onOpenApp: () -> Unit
    val onMic: () -> Unit
    val onApprove: (Int, GrantSpan) -> Unit
    val onDeny: (Int) -> Unit
    val onApproveInApp: () -> Unit

    /** The slim pill / approval strip was tapped: show the full panel. */
    val onExpand: () -> Unit
        get() = {}

    /** Any touch inside the panel: the host restarts the auto-collapse timer. */
    val onInteract: () -> Unit
        get() = {}

    /** The screen-preview card's Send: the host sends the pending look turn. */
    val onPreviewSend: () -> Unit
        get() = {}

    /** The screen-preview card's Cancel: the host drops the pending look turn. */
    val onPreviewCancel: () -> Unit
        get() = {}
}

/**
 * The expanded floating-bubble card (Stitch 27): task header with percent and progress bar, the step list,
 * the amber waiting-for-approval card with its scope chip, and the stop / open-app / talk row.
 *
 * The card never covers the app underneath: its height is capped at [PANEL_MAX_HEIGHT_FRACTION] of the screen.
 * Inside that cap the step list scrolls and yields space first, then the approval card's title/detail scrolls
 * inside its own bound, so the header/progress, the scope chip, the Deny/Allow buttons and the action row stay
 * visible without scrolling. The list holds the last finished steps and the one under way.
 */
@Composable
fun BubblePanel(
    ui: BubblePanelUi,
    actions: BubblePanelActions,
    modifier: Modifier = Modifier,
) {
    // Any touch inside (initial pass, nothing consumed) restarts the host's auto-collapse timer.
    Box(
        modifier.pointerInput(actions) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial)
                    actions.onInteract()
                }
            }
        },
    ) {
        when (ui.display) {
            BubbleSideDisplay.PILL -> BubbleRunningPill(ui, actions)
            BubbleSideDisplay.APPROVAL_STRIP -> BubbleApprovalStrip(ui, actions)
            BubbleSideDisplay.NONE -> Unit
            else -> BubbleExpandedPanel(ui, actions)
        }
    }
}

@Composable
private fun BubbleExpandedPanel(
    ui: BubblePanelUi,
    actions: BubblePanelActions,
) {
    val c = Cp.colors
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxHeight =
        if (screenHeightDp > 0) {
            (screenHeightDp * PANEL_MAX_HEIGHT_FRACTION).dp
        } else {
            PANEL_FALLBACK_MAX_HEIGHT_DP.dp
        }
    // One sentence is as wide as it is; the working card keeps its width while its steps change.
    val width = if (ui.compact) Modifier.width(IntrinsicSize.Max) else Modifier.fillMaxWidth()
    Column(
        width.heightIn(max = maxHeight).clip(Radius.panel).background(c.bgLayer1)
            .hairline(Radius.panel, c.borderStrong)
            .padding(horizontal = Space.lg, vertical = if (ui.compact) Space.xs else Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        BubbleHeader(ui, actions.onHeader)
        if (ui.percent != null) {
            LinearProgressIndicator(
                progress = { ui.percent / PERCENT_SCALE.toFloat() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 4.dp).clip(CircleShape),
                color = c.accent,
                trackColor = c.bgModule,
                strokeCap = StrokeCap.Round,
            )
        }
        // With large letters the question needs the room: a list cut to a sliver says nothing.
        val roomForSteps = ui.approval == null || LocalDensity.current.fontScale < LARGE_LETTERS
        if (ui.steps.isNotEmpty() && roomForSteps) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                    .clip(Radius.xl).background(c.bgBase).padding(Space.md),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                ui.steps.forEach { row -> BubbleStepRow(row) }
            }
        }
        // The approval card is capped to what the fixed rows (header, progress, actions, paddings and gaps —
        // see PANEL_FIXED_RESERVE_DP) leave of the panel cap, and its title/detail scrolls inside that bound, so
        // the scope chip and the Deny/Allow buttons are visible without scrolling even when every other part
        // of the panel is at its largest (long step list, large font scale, longest localization).
        val approvalMaxHeight = (maxHeight - PANEL_FIXED_RESERVE_DP.dp).coerceAtLeast(APPROVAL_MIN_HEIGHT_DP.dp)
        ui.approval?.let { BubbleApprovalSection(it, actions, approvalMaxHeight) }
        ui.screenPreview?.let { preview ->
            ScreenSendPreviewCard(preview, onSend = actions.onPreviewSend, onCancel = actions.onPreviewCancel)
        }
        if (ui.stoppable || ui.approval != null) BubbleActionRow(ui.stoppable, actions)
    }
}

@Composable
private fun BubbleHeader(
    ui: BubblePanelUi,
    onHeader: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch)
            .clickable(role = Role.Button, onClickLabel = ui.header, onClick = onHeader),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        StateDot(c.accent, 8.dp)
        Text(
            ui.header,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            maxLines = if (ui.compact) 3 else 1,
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

@Composable
private fun BubbleStepRow(row: BubbleStepUi) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = row.text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        when (row.state) {
            StepState.DONE ->
                Box(
                    Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, c.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(CpIcons.Check, null, Modifier.size(12.dp), tint = c.accentText) }
            StepState.ACTIVE ->
                Canvas(Modifier.size(20.dp)) {
                    val strokePx = 2.dp.toPx()
                    drawArc(
                        color = c.accent,
                        startAngle = -90f,
                        sweepAngle = ACTIVE_SWEEP_DEGREES,
                        useCenter = false,
                        topLeft = Offset(strokePx / 2, strokePx / 2),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            StepState.PENDING ->
                Box(Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, c.borderStrong, CircleShape))
        }
        Text(
            row.text,
            Modifier.weight(1f),
            style =
                when (row.state) {
                    StepState.ACTIVE -> MaterialTheme.typography.labelLarge
                    else -> MaterialTheme.typography.bodyMedium
                },
            color =
                when (row.state) {
                    StepState.DONE -> c.labelSecondary
                    StepState.ACTIVE -> c.labelPrimary
                    StepState.PENDING -> c.labelTertiary
                },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BubbleApprovalSection(
    approval: BubbleApprovalUi,
    actions: BubblePanelActions,
    maxHeight: Dp,
) {
    val c = Cp.colors
    var spanIndex by remember(approval.id) { mutableStateOf(0) }
    val span = approval.options.getOrElse(spanIndex) { GrantSpan.ONCE }
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).clip(Radius.xl).background(c.warnSoft)
            .hairline(Radius.xl, c.warn)
            .padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Icon(CpIcons.Clock, null, Modifier.size(20.dp), tint = c.warn)
            Text(
                stringResource(R.string.bubble_panel_waiting),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = c.onWarnSoft,
            )
        }
        // Title and detail are the flexible part of the card: they scroll inside the card's height bound while
        // the waiting row above and the scope chip + Deny/Allow buttons below stay put.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                approval.title,
                style = MaterialTheme.typography.titleSmall,
                color = c.labelPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (approval.detail.isNotBlank()) {
                Text(
                    approval.detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = c.labelSecondary,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        BubbleApprovalButtons(
            approval = approval,
            span = span,
            onCycleSpan = { spanIndex = (spanIndex + 1) % approval.options.size },
            actions = actions,
        )
    }
}

@Composable
private fun BubbleApprovalButtons(
    approval: BubbleApprovalUi,
    span: GrantSpan,
    onCycleSpan: () -> Unit,
    actions: BubblePanelActions,
) {
    val c = Cp.colors
    // The scope chip gets its own line and the Deny/Allow row never shares it: on a capped-width panel with a
    // long localized label ("Yalnız bu sefer") the old single row squeezed "İzin ver" into a one-letter-per-line
    // pill (device bug). Both button labels stay on one line at any font scale and in either language.
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (approval.options.isNotEmpty()) BubbleScopeChip(span, onCycleSpan)
        // End-packed flow: one line at normal sizes, and the primary button wraps whole to the next line instead
        // of ever being squeezed (longest localized labels at a large font scale) — labels never clip or wrap.
        FlowRow(
            Modifier.fillMaxWidth().heightIn(min = Space.touch),
            horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            TextButton(onClick = { actions.onDeny(approval.id) }, modifier = Modifier.heightIn(min = Space.touch)) {
                Text(
                    stringResource(R.string.approve_deny),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            val allowRes =
                stringResource(if (approval.allowInApp) R.string.bubble_approve_in_app else R.string.approve_allow)
            Box(
                Modifier.widthIn(min = APPROVE_MIN_WIDTH_DP.dp).heightIn(min = Space.touch).clip(CircleShape)
                    .background(c.accent)
                    .clickable(role = Role.Button, onClickLabel = allowRes) {
                        if (approval.allowInApp) actions.onApproveInApp() else actions.onApprove(approval.id, span)
                    }
                    .padding(horizontal = Space.lg, vertical = Space.sm),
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
}

@Composable
private fun BubbleScopeChip(
    span: GrantSpan,
    onCycleSpan: () -> Unit,
) {
    val c = Cp.colors
    val label =
        stringResource(
            when (span) {
                GrantSpan.ONCE -> R.string.grant_scope_once
                GrantSpan.TASK -> R.string.grant_scope_task
                GrantSpan.HOUR -> R.string.grant_scope_hour
                GrantSpan.ALWAYS -> R.string.grant_scope_always
            },
        )
    Row(
        Modifier.heightIn(min = Space.touch).clip(CircleShape).background(c.bgLayer1).panelLine(CircleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bubble_panel_scope, label)) {
                onCycleSpan()
            }
            .padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(CpIcons.ChevronDown, null, Modifier.size(16.dp), tint = c.labelSecondary)
    }
}

@Composable
private fun BubbleActionRow(
    stoppable: Boolean,
    actions: BubblePanelActions,
) {
    val c = Cp.colors
    val label: @Composable (Int, Color) -> Unit = { res, tint ->
        Text(
            stringResource(res),
            style = MaterialTheme.typography.labelLarge,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    // One row, mic included (the "küçük hap" expanded panel): Stop wraps its short label, Open app takes the
    // remaining width, and only an over-long localized label ellipsizes — the mic never drops to its own row.
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stoppable) {
            Row(
                Modifier.heightIn(min = Space.touch).clip(CircleShape)
                    .hairline(CircleShape, c.error)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.stop_action),
                        onClick = actions.onStopAll,
                    )
                    .padding(horizontal = Space.md, vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Icon(CpIcons.Stop, null, Modifier.size(18.dp), tint = c.error)
                label(R.string.stop_action, c.error)
            }
        }
        Row(
            Modifier.weight(1f).heightIn(min = Space.touch).clip(CircleShape).background(c.bgModule)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.card_act_open)) {
                    actions.onOpenApp()
                }
                .padding(horizontal = Space.md, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Icon(CpIcons.OpenInNew, null, Modifier.size(18.dp), tint = c.accentText)
            label(R.string.card_act_open, c.labelPrimary)
        }
        Box(
            Modifier.size(Space.touch).clip(CircleShape).background(c.bgModule)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.bubble_panel_mic)) {
                    actions.onMic()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(CpIcons.Mic, stringResource(R.string.bubble_panel_mic), Modifier.size(22.dp), tint = c.accentText)
        }
    }
}

private const val ACTIVE_SWEEP_DEGREES = 270f

private const val PERCENT_SCALE = 100

/** The panel may cover at most this share of the screen height; the step list scrolls inside the rest. */
private const val PANEL_MAX_HEIGHT_FRACTION = 0.55f

/** Cap used when the host configuration reports no screen height (a preview or an unusual window). */
private const val PANEL_FALLBACK_MAX_HEIGHT_DP = 640

/** Floor for the primary approval button so its label can never be squeezed into a vertical pill. */
private const val APPROVE_MIN_WIDTH_DP = 96

/** From this font scale on, a waiting question hides the list of steps. */
private const val LARGE_LETTERS = 1.3f

/**
 * Height the fixed panel parts need around the approval card: vertical padding (32) + header row (48) +
 * progress bar (4) + the four `Space.md` gaps between panel sections (48) + the single action row (48).
 * The approval card may use whatever of the panel cap is left; the step list yields the rest.
 */
private const val PANEL_FIXED_RESERVE_DP = 180

/** Smallest approval-card bound, so its chip and buttons stay reachable on unusually short screens. */
private const val APPROVAL_MIN_HEIGHT_DP = 160
