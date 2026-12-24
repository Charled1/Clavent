package dev.clavent.ui.settings

import dev.clavent.notify.QuietHours

/** A stored "HH:mm" normalised, or [fallback] when unset or malformed (quiet hours' first switch-on). */
internal fun quietTimeOrDefault(
    value: String?,
    fallback: String,
): String {
    val parsed = QuietHours.parse(value) ?: return fallback
    return QuietHours.format(parsed.first, parsed.second)
}
