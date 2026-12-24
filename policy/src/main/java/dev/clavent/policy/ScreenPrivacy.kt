package dev.clavent.policy

import dev.clavent.memory.MemoryContentPolicy
import java.util.concurrent.atomic.AtomicBoolean

/** Why a screen look was refused before anything was sent to the model. */
enum class ScreenRefusal { APP_ACCESS_OFF, SECURE_WINDOW, LOCKED }

/** What the screen gate decided for one "bu ne" request. */
sealed interface ScreenPrivacyDecision {
    /** The look may go ahead with [text] (already redacted) and [redactionCount] hidden items. */
    data class Allow(
        val text: String,
        val redactionCount: Int,
        val hasPasswordField: Boolean,
        val financialApp: Boolean,
    ) : ScreenPrivacyDecision

    /** Nothing may be sent; [reason] says what the user should be told. */
    data class Refuse(val reason: ScreenRefusal) : ScreenPrivacyDecision
}

/**
 * One "bu ne" turn at a time: a second look cannot interleave with the first while its preview is
 * up or its turn is being sent. Pure lock; the caller decides when to release.
 */
class ScreenTurnLock {
    private val held = AtomicBoolean(false)

    val isHeld: Boolean get() = held.get()

    fun tryAcquire(): Boolean = held.compareAndSet(false, true)

    fun release() {
        held.set(false)
    }
}

/**
 * A1: the one pure gate for what screen content a "bu ne" request may send to the model.
 *
 * Rules: a locked, unverified session refuses before anything is read out (A7; the saved-PIN
 * unlock of ADR-0042 stays with PolicyEngine tool calls, never with this direct preview read);
 * per-app access OFF refuses; a FLAG_SECURE window (blank/blocked capture) refuses honestly
 * and is never bypassed; password fields, OTP-looking codes and secret assignments are redacted
 * with the shared [MemoryContentPolicy] detector; our own app's sensitive pages (API keys, backup
 * password) get the same line-level redaction; reading a finance app is allowed (user ruling) and
 * only flagged — screen control there stays blocked by the hardline in PolicyEngine, untouched here.
 * ASK also allows here: the preview step (A3) is the user-facing ask for this flow, not a card.
 */
object ScreenPrivacy {
    /** Everything the gate needs; no Android types, so the whole matrix is unit-testable. */
    data class Input(
        val packageName: String?,
        val label: String?,
        val accessLevel: AccessLevel = AccessLevel.ALLOW,
        val text: String,
        val hasPasswordField: Boolean = false,
        /** True when the platform returned no image for this window (FLAG_SECURE). */
        val secureWindow: Boolean = false,
        /** True when the phone is locked and the holder/session is not the verified owner (A7). */
        val lockedUnverified: Boolean = false,
        /** Our own package name, used to spot our sensitive pages. */
        val ownPackage: String? = null,
        /** The caller knows this is one of our sensitive pages (keys, backup password). */
        val ownSensitivePage: Boolean = false,
    )

    fun decide(input: Input): ScreenPrivacyDecision {
        val ownApp = input.packageName != null && input.packageName == input.ownPackage
        val sensitiveLines =
            input.hasPasswordField || input.ownSensitivePage ||
                (ownApp && SENSITIVE_LINE.containsMatchIn(input.text))
        val redacted = MemoryContentPolicy.redact(input.text)
        val text = if (sensitiveLines) SENSITIVE_LINE.replace(redacted, REDACTED_OWN) else redacted
        return when {
            input.lockedUnverified -> ScreenPrivacyDecision.Refuse(ScreenRefusal.LOCKED)
            input.secureWindow -> ScreenPrivacyDecision.Refuse(ScreenRefusal.SECURE_WINDOW)
            input.accessLevel == AccessLevel.OFF -> ScreenPrivacyDecision.Refuse(ScreenRefusal.APP_ACCESS_OFF)
            else ->
                ScreenPrivacyDecision.Allow(
                    text = text,
                    redactionCount = countRedactions(text),
                    hasPasswordField = input.hasPasswordField,
                    financialApp = Hardline.isFinancialApp(input.packageName, input.label),
                )
        }
    }

    private fun countRedactions(text: String): Int = text.split(REDACTION_MARKER).size - 1

    private const val REDACTION_MARKER = "[redacted:"
    private const val REDACTED_OWN = "[redacted:own]"

    /**
     * A sensitive label and the value after its separator ("API anahtarı: …", "Yedek parolası: …",
     * a password field's entered line). The label part may carry words between keyword and `:`/`=`.
     */
    private val SENSITIVE_LINE =
        java.util.regex.Pattern.compile(
            """\b(?:api[\s_-]*key|api anahtarı|access[\s_-]*token|secret|token|""" +
                """parola|şifre|sifre|password|passwd|backup|yedek|pin)\b[^:=\n]*[:=]\s*\S+""",
            java.util.regex.Pattern.CASE_INSENSITIVE or
                java.util.regex.Pattern.UNICODE_CASE or
                java.util.regex.Pattern.UNICODE_CHARACTER_CLASS,
        ).toRegex()
}
