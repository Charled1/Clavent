package dev.clavent.mcp

/** How a tool decides whether its read-back proves the result (ADR-0040, audit C.12). Pure, so it is unit tested. */
object Verify {
    /** Upper bound for a read-back; past it the result is UNVERIFIED, never an error. */
    const val TIMEOUT_MS = 1_500L

    private val SETTINGS_PUT = Regex("^\\s*settings put (system|secure|global) (\\S+) (\\S+)\\s*$")

    // [$], not \$: Android ICU regex misreads \$ (device crash, 2026-12-11).
    private val CHAINED = Regex("[;&|`\\n]|[$]\\(")

    data class SettingsPut(val namespace: String, val key: String, val value: String)

    /** App opened: the package now in front. Null when the caller did not know which package to expect (a bare link). */
    fun foreground(
        expected: String?,
        actual: String?,
    ): Verification? =
        when {
            expected == null -> null
            actual == null -> Verification.UNVERIFIED
            actual == expected -> Verification.VERIFIED
            else -> Verification.CONTRADICTED
        }

    /** Text typed: the field read back. A password field cannot be read, so it is never claimed. */
    fun typed(
        value: String,
        fieldText: String?,
        isPassword: Boolean,
    ): Verification =
        when {
            isPassword || fieldText == null -> Verification.UNVERIFIED
            fieldText.contains(value) -> Verification.VERIFIED
            else -> Verification.CONTRADICTED
        }

    /** A single plain `settings put`; anything chained or substituted is not recognised. */
    fun parseSettingsPut(command: String): SettingsPut? {
        if (CHAINED.containsMatchIn(command)) return null
        val m = SETTINGS_PUT.matchEntire(command) ?: return null
        return SettingsPut(m.groupValues[1], m.groupValues[2], m.groupValues[3])
    }

    fun setting(
        expected: String,
        actual: String?,
    ): Verification {
        val got = actual?.trim()
        return when {
            got.isNullOrEmpty() -> Verification.UNVERIFIED
            got == expected.trim() -> Verification.VERIFIED
            else -> Verification.CONTRADICTED
        }
    }
}
