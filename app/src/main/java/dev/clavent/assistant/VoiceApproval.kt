package dev.clavent.assistant

import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import java.util.Locale

/** What the user said to an approval card. */
enum class Spoken { YES, NO, UNCLEAR }

/** What voice mode does with it; the decision itself still goes through ApprovalCenter.resolve. */
enum class Outcome { ALLOW, DENY, NEEDS_FINGER, NEEDS_UNLOCK, ASK_AGAIN }

/** Round 4 (user 2026-12-06): a card is answered by voice only in voice mode, with one whole word. */
object VoiceApproval {
    private val YES = setOf("onaylıyorum", "gönder")
    private val NO = setOf("hayır", "iptal", "gönderme", "vazgeç")
    private const val DETAIL_MAX = 200

    fun parse(heard: String): Spoken {
        val w = heard.lowercase(Locale("tr")).replace(Regex("[^\\p{L}\\s]"), "").trim()
        return when (w) {
            in YES -> Spoken.YES
            in NO -> Spoken.NO
            else -> Spoken.UNCLEAR
        }
    }

    /** "Hayır" always passes; yes needs an unlocked phone and never covers money or lock (fingerprint only). */
    fun reply(
        kind: ApprovalKind,
        locked: Boolean,
        spoken: Spoken,
    ): Outcome =
        when (spoken) {
            Spoken.NO -> Outcome.DENY
            Spoken.UNCLEAR -> Outcome.ASK_AGAIN
            Spoken.YES ->
                when {
                    ApprovalLook.needsBiometric(kind) -> Outcome.NEEDS_FINGER
                    locked -> Outcome.NEEDS_UNLOCK
                    else -> Outcome.ALLOW
                }
        }

    /** The card read aloud: its title and a plain-text detail; data-looking details are not read. */
    fun question(
        title: String,
        detail: String,
    ): String {
        val d = detail.takeUnless { ApprovalLook.looksLikeData(it) }?.replace(Regex("\\s+"), " ")?.trim()?.take(DETAIL_MAX).orEmpty()
        return if (d.isEmpty()) "$title." else "$title. $d."
    }
}
