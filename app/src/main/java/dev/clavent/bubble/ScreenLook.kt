package dev.clavent.bubble

import android.view.Display
import dev.clavent.R
import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal

/** Longest one-line excerpt of the screen text shown in the "ne gönderilecek" preview (A3). */
const val SCREEN_PREVIEW_EXCERPT_CHARS = 160

/**
 * What the preview card shows before a screen look is sent (A3): the app name, how many items the
 * privacy gate hid, and a short excerpt of the text that will actually go. [hasImage] is set only
 * when a screenshot really is sent with the turn; the text look flow never sets it.
 */
data class ScreenSendPreviewUi(
    val appLabel: String,
    val redactionCount: Int,
    val excerpt: String,
    val hasPasswordField: Boolean = false,
    val hasImage: Boolean = false,
    /** A8: Clavent is working on the background display; this preview still reads the user's screen. */
    val backgroundWorkRunning: Boolean = false,
)

/** Builds the preview from an allowed gate decision; the excerpt is the redacted text, one line. */
fun buildScreenSendPreview(
    appLabel: String,
    decision: ScreenPrivacyDecision.Allow,
    hasImage: Boolean = false,
    backgroundWorkRunning: Boolean = false,
): ScreenSendPreviewUi {
    val flat = decision.text.replace(WHITESPACE, " ").trim()
    val excerpt =
        if (flat.length <= SCREEN_PREVIEW_EXCERPT_CHARS) {
            flat
        } else {
            flat.take(SCREEN_PREVIEW_EXCERPT_CHARS) + "…"
        }
    return ScreenSendPreviewUi(
        appLabel = appLabel,
        redactionCount = decision.redactionCount,
        excerpt = excerpt,
        hasPasswordField = decision.hasPasswordField,
        hasImage = hasImage,
        backgroundWorkRunning = backgroundWorkRunning,
    )
}

/**
 * A8: background work is running only while an app occupies a non-default (virtual) display.
 * A bubble look always reads the user's own display; this flag only names that fact in the preview.
 */
fun bubbleBackgroundWorkRunning(
    occupied: Boolean,
    displayId: Int?,
): Boolean = occupied && displayId != null && displayId != Display.DEFAULT_DISPLAY

/**
 * A3: the preview step is a user-facing UI step, not an approval card. It shows only when the
 * "Göndermeden önce göster" setting is on (default) and the gate allowed the look; a refused look
 * shows its refusal message instead of a preview.
 */
fun shouldShowScreenPreview(
    showBeforeSend: Boolean,
    decision: ScreenPrivacyDecision,
): Boolean = showBeforeSend && decision is ScreenPrivacyDecision.Allow

/** The look prompt with the user's optional short text appended; blank text adds nothing. */
fun screenLookPromptText(
    basePrompt: String,
    customText: String?,
): String {
    val extra = customText?.trim().orEmpty()
    return if (extra.isEmpty()) basePrompt else basePrompt + "\n" + extra
}

/**
 * A7: a bubble look reads the screen directly, outside PolicyEngine, so a locked phone (or a lock
 * session the owner gate would refuse) makes the look unverified: the holder must unlock first.
 */
fun screenLookLocked(
    keyguardLocked: Boolean,
    ownerGateRefuses: Boolean,
): Boolean = keyguardLocked || ownerGateRefuses

/** The honest user message for a refused look (secure window, app access off, locked phone). */
fun screenRefusalLabelRes(reason: ScreenRefusal): Int =
    when (reason) {
        ScreenRefusal.SECURE_WINDOW -> R.string.screen_look_secure_blocked
        ScreenRefusal.APP_ACCESS_OFF -> R.string.screen_look_off_blocked
        ScreenRefusal.LOCKED -> R.string.screen_look_locked_blocked
    }

/** What a screen-look request came to: sent, waiting on the preview, refused, or already in flight. */
sealed interface ScreenLookOutcome {
    data object Sent : ScreenLookOutcome

    data class Preview(val preview: ScreenSendPreviewUi) : ScreenLookOutcome

    data class Refused(val reason: ScreenRefusal) : ScreenLookOutcome

    data object Busy : ScreenLookOutcome
}

private val WHITESPACE = Regex("\\s+")
