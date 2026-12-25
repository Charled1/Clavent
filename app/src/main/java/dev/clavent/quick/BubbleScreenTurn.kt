package dev.clavent.quick

import android.view.Display
import android.widget.Toast
import dev.clavent.R
import dev.clavent.bubble.BubblePanelUi
import dev.clavent.bubble.BubbleSideDisplay
import dev.clavent.bubble.ScreenActionPreviewUi
import dev.clavent.bubble.ScreenDoOutcome
import dev.clavent.bubble.ScreenDoRefusal
import dev.clavent.bubble.attachScreenCounters
import dev.clavent.bubble.awaitBusyTurnEnd
import dev.clavent.bubble.lockedUnverifiedForScreenLook
import dev.clavent.bubble.screenAuditSink
import dev.clavent.bubble.screenRefusalLabelRes
import dev.clavent.policy.AppAccessStore
import dev.clavent.policy.AppAction
import dev.clavent.policy.ScreenAudit
import dev.clavent.policy.ScreenCounterRefusal
import dev.clavent.policy.ScreenCounters
import dev.clavent.policy.ScreenPrivacy
import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.ScreenDoBudget
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun Bubble.previewUp(): Boolean = pendingLook != null

/** The gate's view of the app behind the bubble: its tree text (passwords masked), access level. */
internal fun Bubble.screenLookDecision(appLabel: String): ScreenPrivacyDecision {
    val pkg = foregroundApp()
    // A7: on a locked phone the preview must not read the screen at all — the holder is
    // unverified for this direct read, and the owner gate would refuse the tools anyway.
    if (lockedUnverifiedForScreenLook(context)) {
        return ScreenPrivacy.decide(
            ScreenPrivacy.Input(
                packageName = pkg,
                label = appLabel,
                text = "",
                lockedUnverified = true,
                ownPackage = context.packageName,
            ),
        )
    }
    // A8: a bubble look is about the app behind the bubble — always the user's own display,
    // never the background target a running job may hold (the preview says so when it does).
    val nodes =
        runCatching {
            PhoneAccessibilityService.instance?.snapshot(displayId = Display.DEFAULT_DISPLAY)?.nodes
        }.getOrNull()
            .orEmpty()
    val text = nodes.mapNotNull { node -> if (node.password) "••••" else node.label }.joinToString("\n")
    val level =
        AppAccessStore.shared(context)
            .level(pkg, AppAction.READ)
    return ScreenPrivacy.decide(
        ScreenPrivacy.Input(
            packageName = pkg,
            label = appLabel,
            accessLevel = level,
            text = text,
            hasPasswordField = nodes.any { it.password },
            ownPackage = context.packageName,
        ),
    )
}

// A9: one counter + one audit line per gate decision (counts only, never screen text).
internal fun Bubble.recordLookDecision(decision: ScreenPrivacyDecision) {
    attachScreenCounters(context)
    val sink = screenAuditSink(context)
    val pkg = foregroundApp()
    when (decision) {
        is ScreenPrivacyDecision.Allow -> {
            ScreenCounters.recordLook(
                redactions = decision.redactionCount,
                bytes = decision.text.length,
            )
            sink(
                ScreenAudit.lookLine(
                    pkg = pkg,
                    kind = "text",
                    bytes = decision.text.length,
                    redactions = decision.redactionCount,
                    refusal = null,
                ),
            )
        }
        is ScreenPrivacyDecision.Refuse -> {
            val reason =
                when (decision.reason) {
                    ScreenRefusal.SECURE_WINDOW ->
                        ScreenCounterRefusal.SECURE_WINDOW
                    ScreenRefusal.APP_ACCESS_OFF ->
                        ScreenCounterRefusal.APP_ACCESS_OFF
                    ScreenRefusal.LOCKED ->
                        ScreenCounterRefusal.LOCKED
                }
            ScreenCounters.recordRefusal(reason = reason)
            sink(
                ScreenAudit.lookLine(
                    pkg = pkg,
                    kind = "text",
                    bytes = 0,
                    redactions = 0,
                    refusal = reason,
                ),
            )
        }
    }
}

/** A9: a "Bunu yap" decision counts as an action (preview) or a refusal by reason. */
internal fun Bubble.recordDoDecision(outcome: ScreenDoOutcome) {
    attachScreenCounters(context)
    val sink = screenAuditSink(context)
    val pkg = foregroundApp()
    when (outcome) {
        is ScreenDoOutcome.Preview ->
            recordDoPreview(pkg, sink, outcome.preview)
        is ScreenDoOutcome.Refused ->
            recordDoRefusal(pkg, sink, outcome.reason)
        ScreenDoOutcome.Busy -> recordScreenBusy(isLook = false)
        ScreenDoOutcome.BlankInstruction -> Unit
    }
}

internal fun Bubble.recordDoPreview(
    pkg: String?,
    sink: (String) -> Unit,
    preview: ScreenActionPreviewUi,
) {
    ScreenCounters.recordAction(redactions = preview.redactionCount)
    sink(
        ScreenAudit.actionLine(
            pkg = pkg,
            tool = "screen_do",
            effect = "preview",
            refusal = null,
        ),
    )
}

internal fun Bubble.recordDoRefusal(
    pkg: String?,
    sink: (String) -> Unit,
    reason: ScreenDoRefusal,
) {
    val counted =
        when (reason) {
            ScreenDoRefusal.FINANCE_APP ->
                ScreenCounterRefusal.FINANCE
            ScreenDoRefusal.SECURE_WINDOW ->
                ScreenCounterRefusal.SECURE_WINDOW
            ScreenDoRefusal.APP_ACCESS_OFF ->
                ScreenCounterRefusal.APP_ACCESS_OFF
            ScreenDoRefusal.LOCKED -> ScreenCounterRefusal.LOCKED
        }
    ScreenCounters.recordRefusal(reason = counted)
    sink(
        ScreenAudit.actionLine(
            pkg = pkg,
            tool = "screen_do",
            effect = null,
            refusal = counted,
        ),
    )
}

/** A9: a look/do that never reached the gate still counts once, as busy. */
internal fun Bubble.recordScreenBusy(isLook: Boolean) {
    attachScreenCounters(context)
    val sink = screenAuditSink(context)
    val pkg = foregroundApp()
    val reason = ScreenCounterRefusal.BUSY
    ScreenCounters.recordRefusal(reason = reason)
    if (isLook) {
        sink(
            ScreenAudit.lookLine(
                pkg = pkg,
                kind = "text",
                bytes = 0,
                redactions = 0,
                refusal = reason,
            ),
        )
    } else {
        sink(
            ScreenAudit.actionLine(
                pkg = pkg,
                tool = "screen_do",
                effect = null,
                refusal = reason,
            ),
        )
    }
}

internal fun Bubble.showScreenPreviewPanel() {
    val pending = pendingLook ?: return
    panelUi =
        BubblePanelUi(
            header = context.getString(R.string.screen_preview_title),
            percent = null,
            steps = emptyList(),
            approval = null,
            stoppable = false,
            display = BubbleSideDisplay.EXPANDED,
            screenPreview = pending.preview,
        )
    setSide(Bubble.Side.LABEL, bubbleComposeView(), touchable = true)
}

internal fun Bubble.onDoubleTapLook(appLabel: String) = askAbout(appLabel, R.string.bubble_prompt_look)

internal fun Bubble.showRefusalToast(
    reason: ScreenRefusal,
    appLabel: String,
) {
    val res = screenRefusalLabelRes(reason)
    val message =
        if (reason == ScreenRefusal.APP_ACCESS_OFF) {
            context.getString(res, appLabel)
        } else {
            context.getString(res)
        }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

internal fun Bubble.showBusyToast() {
    Toast.makeText(context, R.string.screen_look_busy, Toast.LENGTH_LONG).show()
}

/** The budget lives for this turn only: it disarms when the turn goes idle (or after the timeout). */
internal fun Bubble.disarmScreenDoBudgetWhenTurnEnds() {
    scope.launch {
        try {
            withTimeoutOrNull(Bubble.SCREEN_DO_BUDGET_TIMEOUT_MS) {
                awaitBusyTurnEnd(chat.anyBusy)
            }
        } finally {
            ScreenDoBudget.disarm()
        }
    }
}
