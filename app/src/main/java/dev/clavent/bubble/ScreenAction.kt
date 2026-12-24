package dev.clavent.bubble

import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal
import dev.clavent.tools.screen.ScreenDoBudget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** A5: one bubble "Bunu yap" turn changes the screen at most this many times (the tools budget enforces it). */
const val MAX_SCREEN_ACTION_STEPS = ScreenDoBudget.MAX_STEPS

/** What the "Bunu yap" plan card shows before anything is sent (A4/A5): the app, the user's own words, the cap. */
data class ScreenActionPreviewUi(
    val appLabel: String,
    val instruction: String,
    val maxSteps: Int = MAX_SCREEN_ACTION_STEPS,
    val hasPasswordField: Boolean = false,
    val redactionCount: Int = 0,
)

/** Why a "Bunu yap" request may not go ahead; the finance case never even gets a preview. */
enum class ScreenDoRefusal { FINANCE_APP, SECURE_WINDOW, APP_ACCESS_OFF, LOCKED }

/** What a "Bunu yap" request came to: waiting on its plan preview, refused, blank, or already in flight. */
sealed interface ScreenDoOutcome {
    data class Preview(val preview: ScreenActionPreviewUi) : ScreenDoOutcome

    data class Refused(val reason: ScreenDoRefusal) : ScreenDoOutcome

    data object Busy : ScreenDoOutcome

    data object BlankInstruction : ScreenDoOutcome
}

/**
 * A4/A5: the pure decision behind the "Bunu yap" preview. A finance app is refused outright (screen
 * control there stays blocked; reading stays allowed elsewhere), a gate refusal keeps its reason, and
 * only an allowed, non-finance look becomes a preview capped at [MAX_SCREEN_ACTION_STEPS] steps. The
 * steps themselves still run through the normal PolicyEngine approval path — this decides what is sent.
 * A held screen lease (another job on the background display) refuses as busy, like the engine lease:
 * the user's foreground screen and the agent's screen must not fight over one turn.
 */
fun planScreenDo(
    appLabel: String,
    instruction: String?,
    decision: ScreenPrivacyDecision,
    busy: Boolean,
    /** A8: another job holds the screen (background lease); a do request must not fight it. */
    leaseHeld: Boolean = false,
): ScreenDoOutcome {
    val text = instruction?.trim().orEmpty()
    return when {
        busy || leaseHeld -> ScreenDoOutcome.Busy
        text.isEmpty() -> ScreenDoOutcome.BlankInstruction
        decision is ScreenPrivacyDecision.Refuse -> ScreenDoOutcome.Refused(screenDoRefusal(decision.reason))
        decision is ScreenPrivacyDecision.Allow && decision.financialApp ->
            ScreenDoOutcome.Refused(ScreenDoRefusal.FINANCE_APP)
        else -> {
            val allow = decision as ScreenPrivacyDecision.Allow
            ScreenDoOutcome.Preview(
                ScreenActionPreviewUi(
                    appLabel = appLabel,
                    instruction = text,
                    hasPasswordField = allow.hasPasswordField,
                    redactionCount = allow.redactionCount,
                ),
            )
        }
    }
}

/** The gate refusal in "Bunu yap" words (the look flow maps the same reasons in ScreenLook.kt). */
fun screenDoRefusal(reason: ScreenRefusal): ScreenDoRefusal =
    when (reason) {
        ScreenRefusal.SECURE_WINDOW -> ScreenDoRefusal.SECURE_WINDOW
        ScreenRefusal.APP_ACCESS_OFF -> ScreenDoRefusal.APP_ACCESS_OFF
        ScreenRefusal.LOCKED -> ScreenDoRefusal.LOCKED
    }

/**
 * The "Bunu yap" turn text (A4/A5): the user's instruction inside the localized template that carries the
 * step cap and the scoped-approval rule. Placeholders are filled here so the whole text is unit-testable.
 */
fun buildScreenDoPrompt(
    template: String,
    instruction: String,
    maxSteps: Int,
): String = template.replace("%1\$s", instruction.trim()).replace("%2\$d", maxSteps.toString())

/** Suspends until a busy flow has been seen busy and then idle again: one chat turn's lifetime (A5 disarm). */
suspend fun awaitBusyTurnEnd(busy: Flow<Boolean>) {
    busy.first { it }
    busy.first { !it }
}
