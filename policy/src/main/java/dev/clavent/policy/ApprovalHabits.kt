package dev.clavent.policy

import android.content.SharedPreferences

/**
 * How often the user already said yes to the same thing: the same tool, in the same app, to the same person. From the
 * third time on the card itself says so beside its "next time" choice, so the setting comes to the user. It answers nothing.
 */
class ApprovalHabits(private val prefs: SharedPreferences) {
    fun yeses(key: String?): Int = key?.let { prefs.getInt(it, 0) } ?: 0

    /** A no starts the count again: that was not a habit. */
    fun answered(
        key: String?,
        yes: Boolean,
    ) {
        if (key == null) return
        prefs.edit().apply { if (yes) putInt(key, yeses(key) + 1) else remove(key) }.apply()
    }

    companion object {
        const val PREFS = "approval_habits"

        /** The yes that makes it a habit is the third, so the card before it already offers. */
        const val HABIT = 2

        fun keyOf(scope: TaskCalls.ApprovalScope?): String? = scope?.takeIf { it.eligibleKind() }?.let { "${it.tool}|${it.pkg}|${it.target?.fingerprint.orEmpty()}" }
    }
}
