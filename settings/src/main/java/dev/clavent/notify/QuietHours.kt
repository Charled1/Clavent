package dev.clavent.notify

import android.content.SharedPreferences
import dev.clavent.automation.AgentTask
import java.time.LocalDateTime

/**
 * E3: the one quiet-hours rule (spec 2026-11-28-notify-kinds-design). Kept in the app's "settings" prefs. Quiet means a
 * silent post: results, progress, proactive and suggestions still arrive, without sound. Approvals and reminders never
 * ask this.
 */
object QuietHours {
    const val PREFS = "settings"
    const val KEY_FROM = "quietFrom"
    const val KEY_TO = "quietTo"
    const val KEY_ENABLED = "quietEnabled"

    /** A switch the user set wins; before E3 there was none, so two saved times meant "on". */
    fun enabled(
        stored: Boolean?,
        from: String?,
        to: String?,
    ): Boolean = stored ?: (parse(from) != null && parse(to) != null)

    fun active(
        now: LocalDateTime,
        enabled: Boolean,
        from: String?,
        to: String?,
    ): Boolean = enabled && AgentTask.inQuietHours(now, from, to)

    fun active(
        prefs: SharedPreferences,
        now: LocalDateTime = LocalDateTime.now(),
    ): Boolean {
        val from = prefs.getString(KEY_FROM, null)
        val to = prefs.getString(KEY_TO, null)
        val stored = if (prefs.contains(KEY_ENABLED)) prefs.getBoolean(KEY_ENABLED, false) else null
        return active(now, enabled(stored, from, to), from, to)
    }

    fun format(
        h: Int,
        m: Int,
    ): String = "%02d:%02d".format(h, m)

    fun parse(s: String?): Pair<Int, Int>? {
        val parts = s?.trim()?.split(":")?.takeIf { it.size == 2 } ?: return null
        val h = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val m = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return h to m
    }
}
