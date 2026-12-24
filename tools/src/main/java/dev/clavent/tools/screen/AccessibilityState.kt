package dev.clavent.tools.screen

import android.content.Context
import android.provider.Settings

/**
 * Our accessibility service seen from the system: truly [OFF] (not in the enabled-services
 * setting), [BOUND] (the service instance is connected), or [ENABLED_NOT_BOUND] — still
 * enabled in Settings, but another tool holding UiAutomation has unbound us for now.
 */
enum class AccessibilityState { OFF, BOUND, ENABLED_NOT_BOUND }

/** The three-state decision: a live binding wins, then the system setting, then off. */
fun accessibilityState(
    enabledInSettings: Boolean,
    bound: Boolean,
): AccessibilityState =
    when {
        bound -> AccessibilityState.BOUND
        enabledInSettings -> AccessibilityState.ENABLED_NOT_BOUND
        else -> AccessibilityState.OFF
    }

/**
 * True when the `enabled_accessibility_services` setting (colon-separated flattened component
 * names, short or full form) lists this service.
 */
fun enabledServiceSettingContains(
    setting: String?,
    packageName: String,
    className: String,
): Boolean {
    if (setting.isNullOrBlank()) return false
    val shortName =
        if (className.startsWith(packageName + ".")) {
            "$packageName/${className.removePrefix(packageName)}"
        } else {
            null
        }
    return setting.split(':').any { it == "$packageName/$className" || it == shortName }
}

/** The device state of our accessibility service right now (system setting plus live binding). */
fun Context.currentAccessibilityState(): AccessibilityState {
    val setting =
        Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
    val enabled =
        enabledServiceSettingContains(
            setting,
            packageName,
            PhoneAccessibilityService::class.java.name,
        )
    return accessibilityState(enabled, PhoneAccessibilityService.instance != null)
}

/** What the agent is told while the service is enabled but another tool holds accessibility. */
const val A11Y_SUSPENDED_HINT =
    "The Clavent accessibility service is enabled in system settings but is not bound right now: " +
        "another tool is using accessibility and has temporarily suspended it. It reconnects by itself " +
        "when that tool finishes; do not ask the user to turn it on again."

/** What the agent is told while the service is simply not enabled. */
const val A11Y_OFF_HINT =
    "The Clavent accessibility service is off. Ask the user to enable it: Settings → Accessibility → Clavent."

/** The unavailable-service message for [state] (the bound state never reaches a tool error). */
fun unavailableTextFor(state: AccessibilityState): String =
    if (state == AccessibilityState.ENABLED_NOT_BOUND) A11Y_SUSPENDED_HINT else A11Y_OFF_HINT

/** The unavailable-service message for the current device state. */
fun a11yUnavailableText(): String {
    val enabled = PhoneAccessibilityService.enabledInSettings()
    val bound = PhoneAccessibilityService.instance != null
    return unavailableTextFor(accessibilityState(enabled, bound))
}
