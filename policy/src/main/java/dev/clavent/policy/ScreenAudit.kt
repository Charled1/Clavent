package dev.clavent.policy

/**
 * A9 audit lines for the screen assistant: package, capture kind, byte count, redactions and the
 * decision — never screen text, instructions or typed content. Tokens are sanitised to
 * `[A-Za-z0-9._-]` (anything else becomes `_`) so a hostile package or tool name cannot forge a
 * second audit line or smuggle a decision into this one.
 */
object ScreenAudit {
    /** `screen_look pkg=… kind=… bytes=… redactions=… decision=allow|refuse reason=…` */
    fun lookLine(
        pkg: String?,
        kind: String,
        bytes: Int,
        redactions: Int,
        refusal: ScreenCounterRefusal?,
    ): String {
        val head =
            "screen_look pkg=${safe(pkg)} kind=${safe(kind)} " +
                "bytes=${bytes.coerceAtLeast(0)} redactions=${redactions.coerceAtLeast(0)}"
        return if (refusal == null) {
            "$head decision=allow"
        } else {
            "$head decision=refuse reason=${refusal.auditName}"
        }
    }

    /** `screen_action pkg=… tool=… decision=allow effect=…` (or a refusal with its reason). */
    fun actionLine(
        pkg: String?,
        tool: String,
        effect: String?,
        refusal: ScreenCounterRefusal?,
    ): String {
        val head = "screen_action pkg=${safe(pkg)} tool=${safe(tool)}"
        return if (refusal == null) {
            "$head decision=allow effect=${safe(effect)}"
        } else {
            "$head decision=refuse reason=${refusal.auditName}"
        }
    }

    /** One audit token: safe characters kept, everything else (spaces, quotes, newlines) becomes `_`. */
    fun safe(token: String?): String {
        if (token.isNullOrBlank()) return "?"
        return token.map { char ->
            if (char.isLetterOrDigit() || char in SAFE_CHARS) char else '_'
        }.joinToString("")
    }

    private const val SAFE_CHARS = "._-"
}
