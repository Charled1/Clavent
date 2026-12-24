package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.tools.screen.AccessibilityState

/**
 * The note under an enabled capability switch whose permission the phone has not given (B.11a), or null. Screen
 * control works through accessibility or Shizuku; notification tools need the notification listener. Enabled but
 * unbound accessibility (suspended by another tool) gets its own note and no fix button.
 */
fun capabilityMissing(
    group: String,
    enabled: Boolean,
    accessibility: AccessibilityState,
    shizuku: Boolean,
    listener: Boolean,
): Int? =
    when {
        !enabled -> null
        group == "screen" && !shizuku && accessibility == AccessibilityState.ENABLED_NOT_BOUND ->
            R.string.a11y_suspended
        group == "screen" && !shizuku && accessibility == AccessibilityState.OFF -> R.string.grp_missing_screen
        group == "notify" && !listener -> R.string.grp_missing_notify
        else -> null
    }
