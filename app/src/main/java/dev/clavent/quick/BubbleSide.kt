package dev.clavent.quick

import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.bubble.BubblePanelUi
import dev.clavent.bubble.BubbleSideDisplay
import dev.clavent.bubble.BubbleStepUi
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** Puts [view] beside the bubble as the side window of [kind], replacing whatever was there. */
internal fun Bubble.setSide(
    kind: Bubble.Side,
    view: View,
    touchable: Boolean,
) {
    removeSide()
    val flags =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (
                if (touchable) {
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                } else {
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                }
            )
    val lp =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        )
    side = view
    sideKind = kind
    sideLp = lp
    placeSide(lp)
    if (runCatching { wm.addView(view, lp) }.isFailure) {
        (view.tag as? OverlayComposeOwner)?.destroy()
        side = null
        sideKind = Bubble.Side.NONE
        sideLp = null
        return
    }
    view.setOnTouchListener { _, e ->
        if (e.actionMasked == MotionEvent.ACTION_OUTSIDE && sideController.onOutsideTap()) refreshSideDisplay()
        false
    }
    view.alpha = 0f
    view.animate().alpha(1f).setDuration(140).start()
    root?.let {
        it.animate().cancel()
        it.alpha = 1f
    }
}

internal fun Bubble.placeSide(lp: WindowManager.LayoutParams) {
    val b = rootLp ?: return
    val width = context.resources.displayMetrics.widthPixels
    val win = dp(Bubble.DISC_DP + 2 * Bubble.MARGIN_DP)
    val onLeft = b.x + win / 2 < width / 2
    lp.gravity = Gravity.TOP or if (onLeft) Gravity.START else Gravity.END
    lp.x = if (onLeft) b.x + win else width - b.x
    lp.y = (b.y + dp(8)).coerceAtLeast(0)
}

internal fun Bubble.positionSide() {
    val v = side ?: return
    val lp = sideLp ?: return
    placeSide(lp)
    runCatching { wm.updateViewLayout(v, lp) }
}

/** Feeds the latest collection state into the pill controller (a pending approval wins over running). */
internal fun Bubble.feedSideController(
    waiting: Boolean,
    approvalId: Int?,
) {
    if (waiting && approvalId != null) {
        sideController.onApprovalPending(approvalId)
    } else {
        sideController.onTaskRunning()
    }
}

internal fun Bubble.sideShowing(): Boolean = sideKind == Bubble.Side.LABEL || sideKind == Bubble.Side.APPROVAL

internal fun Bubble.removeSide(reset: Boolean = false) {
    expandJob?.cancel()
    expandJob = null
    if (reset) sideController.onHidden()
    side?.let {
        runCatching { wm.removeView(it) }
        (it.tag as? OverlayComposeOwner)?.destroy()
    }
    side = null
    sideKind = Bubble.Side.NONE
    sideLp = null
    wakeUp()
}

/** Status card (the step under way, or how the task ended) as the Stitch 27 panel. */
internal fun Bubble.showLabel(
    text: String,
    /** Working: the panel offers "Stop" (Tasarım 5 güven); it asks before stopping. */
    stoppable: Boolean = false,
    steps: List<BubbleStepUi> = emptyList(),
    percent: Int? = null,
    compact: Boolean = false,
) {
    panelUi =
        BubblePanelUi(
            header = text,
            percent = percent,
            steps = steps,
            approval = null,
            stoppable = stoppable,
            compact = compact,
            display = sideController.display,
        )
    if (sideKind == Bubble.Side.LABEL && side != null) {
        positionSide()
        return
    }
    setSide(Bubble.Side.LABEL, bubbleComposeView(), touchable = true)
    restartExpandCollapse()
}

/** Permission question answered right here, without leaving the app the user is in. */
internal fun Bubble.showApproval(
    p: ApprovalCenter.Pending,
    header: String,
    steps: List<BubbleStepUi>,
    percent: Int?,
) {
    if (sideKind == Bubble.Side.APPROVAL && panelUi?.approval?.id == p.id) {
        panelUi =
            panelUi?.copy(
                header = header,
                percent = percent,
                steps = steps,
                display = sideController.display,
            )
        positionSide()
        return
    }
    panelUi =
        BubblePanelUi(
            header = header,
            percent = percent,
            steps = steps,
            approval = bubbleApproval(p, words),
            stoppable = true,
            display = sideController.display,
        )
    setSide(Bubble.Side.APPROVAL, bubbleComposeView(), touchable = true)
    restartExpandCollapse()
}

/** Bubble or pill tapped while the pill/strip is up: expand the panel instead of opening the app. */
internal fun Bubble.expandSide(): Boolean {
    if (!sideController.canExpand) return false
    sideController.onExpand()
    refreshSideDisplay()
    restartExpandCollapse()
    return true
}

/** Any touch inside the expanded panel: restart its idle timer (the poll loop reads the reset deadline). */
internal fun Bubble.onSideInteract() {
    sideController.onTouch()
    restartExpandCollapse()
}

/** Re-renders the side window at the controller's current display and re-fits its wrap-content window. */
internal fun Bubble.refreshSideDisplay(display: BubbleSideDisplay = sideController.display) {
    panelUi = panelUi?.copy(display = display)
    positionSide()
}

/** Arms the idle-collapse poll for an expanded panel; touches only move the controller's deadline. */
internal fun Bubble.restartExpandCollapse() {
    if (!sideController.isExpanded) return
    if (expandJob?.isActive == true) return
    expandJob =
        scope.launch {
            while (isActive && sideController.isExpanded) {
                delay(Bubble.EXPAND_TICK_MS)
                if (sideController.onTick()) {
                    refreshSideDisplay()
                    break
                }
            }
            expandJob = null
        }
}

/** Collection updates reach here every emission; an armed poll keeps its deadline, a new expansion arms it. */
internal fun Bubble.scheduleExpandCollapse() = restartExpandCollapse()

internal fun Bubble.showDismissTarget(on: Boolean) {
    if (!on) {
        dismissTarget?.let { runCatching { wm.removeView(it) } }
        dismissTarget = null
        return
    }
    if (dismissTarget != null) return
    val tv =
        text(13f, bold = true).apply {
            setText(R.string.card_act_hide)
            gravity = Gravity.CENTER
            setPadding(dp(20), 0, dp(20), 0)
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(Bubble.DISMISS_H_DP) / 2f
                    setColor(Bubble.PANEL)
                    setStroke(dp(1), Bubble.PANEL_STROKE)
                }
        }
    val lp =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            dp(Bubble.DISMISS_H_DP),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(Bubble.DISMISS_BOTTOM_DP)
        }
    if (runCatching { wm.addView(tv, lp) }.isSuccess) dismissTarget = tv
}

/** The bubble's centre is within reach of the hide target at the bottom centre of the screen. */
internal fun Bubble.overDismiss(
    lp: WindowManager.LayoutParams,
    win: Int,
): Boolean {
    val m = context.resources.displayMetrics
    val cx = lp.x + win / 2f
    val cy = lp.y + win / 2f
    val ty = m.heightPixels - dp(Bubble.DISMISS_BOTTOM_DP) - dp(Bubble.DISMISS_H_DP) / 2f
    return hypot(cx - m.widthPixels / 2f, cy - ty) < dp(Bubble.DISMISS_REACH_DP)
}

internal fun Bubble.highlightDismiss(on: Boolean) {
    val t = dismissTarget ?: return
    val scale = if (on) 1.15f else 1f
    if (t.scaleX != scale) t.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
    (t.background as? GradientDrawable)?.setColor(if (on) Bubble.STOP else Bubble.PANEL)
}

/**
 * C-1: a tap carries the approval id it was rendered for; it answers only while that same card
 * is still the pending one, so a newer card that replaced it in the meantime is never answered.
 */
internal fun Bubble.resolveBubbleApproval(
    renderedId: Int,
    allow: Boolean,
    span: GrantSpan = GrantSpan.ONCE,
) {
    bubbleTapResolveId(renderedId, panelUi?.approval?.id)?.let { approvals.resolve(it, allow, grantSpan = span) }
}
