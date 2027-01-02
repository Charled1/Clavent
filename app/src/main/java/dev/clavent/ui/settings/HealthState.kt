package dev.clavent.ui.settings

import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import dev.clavent.R
import dev.clavent.brain.BrainNative
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.setup.SetupLinks
import dev.clavent.setup.ShizukuSetup
import dev.clavent.setup.shizukuSetup
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.accessibilityState

/** Reads what the health band needs from the device; re-read whenever [resumed] changes (the screen came back). */
@Composable
fun rememberHealthInputs(resumed: Int): HealthInputs {
    val context = LocalContext.current
    val shizuku by ShizukuShell.state.collectAsState()
    val bound by PhoneAccessibilityService.boundFlow.collectAsState()
    LaunchedEffect(resumed) { ShizukuShell.refresh() }
    return remember(resumed, shizuku, bound) {
        val a11yState =
            accessibilityState(PhoneAccessibilityService.enabledInSettings(), bound)
        HealthInputs(
            engineReady = BrainNative.available,
            accessibility = a11yState == AccessibilityState.BOUND,
            a11ySuspended = a11yState == AccessibilityState.ENABLED_NOT_BOUND,
            privileged = shizuku == ShizukuState.READY,
            shizuku =
                shizukuSetup(
                    SetupLinks.isShizukuInstalled { context.packageManager.getLaunchIntentForPackage(it) != null },
                    shizuku,
                ),
            notificationListener = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName),
            batteryUnrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
        )
    }
}

/** What the health band's "Fix" button does for an issue. */
sealed interface HealthFix {
    data class Page(val page: SettingsPage) : HealthFix

    data object AccessibilitySettings : HealthFix

    data object NotificationAccess : HealthFix

    /** The system's own question about running without the battery limit. */
    data object BatteryExemption : HealthFix

    /** Shizuku is running but has not allowed this app: ask now. */
    data object ShizukuPermission : HealthFix

    /** Shizuku is installed but stopped: open it so the user can start it. */
    data object OpenShizuku : HealthFix

    data class Url(val url: String) : HealthFix
}

/** One-line message for the health band. */
fun healthMessage(
    issue: HealthIssue,
    shizuku: ShizukuSetup = ShizukuSetup.NOT_RUNNING,
): Int =
    when (issue) {
        HealthIssue.PRIVILEGED ->
            when (shizuku) {
                ShizukuSetup.NOT_INSTALLED -> R.string.health_shizuku_missing
                ShizukuSetup.NO_PERMISSION -> R.string.health_shizuku_permission
                ShizukuSetup.UNSUPPORTED -> R.string.health_shizuku_unsupported
                ShizukuSetup.NOT_RUNNING, ShizukuSetup.READY -> R.string.health_privileged
            }
        HealthIssue.ENGINE -> R.string.health_engine
        HealthIssue.ACCESSIBILITY -> R.string.health_a11y
        HealthIssue.LISTENER -> R.string.health_listener
        HealthIssue.BATTERY -> R.string.health_battery
    }

/** Where "Fix" takes the user: the system accessibility screen, or the Settings page that can solve it. */
fun healthFix(
    issue: HealthIssue,
    shizuku: ShizukuSetup = ShizukuSetup.UNSUPPORTED,
): HealthFix =
    when (issue) {
        HealthIssue.PRIVILEGED ->
            when (shizuku) {
                ShizukuSetup.NOT_INSTALLED -> HealthFix.Url(SetupLinks.SHIZUKU_NEXT_RELEASES)
                ShizukuSetup.NOT_RUNNING -> HealthFix.OpenShizuku
                ShizukuSetup.NO_PERMISSION -> HealthFix.ShizukuPermission
                ShizukuSetup.UNSUPPORTED, ShizukuSetup.READY -> HealthFix.Page(SettingsPage.PHONE_CONTROL)
            }
        HealthIssue.ENGINE -> HealthFix.Page(SettingsPage.DIAGNOSTICS)
        HealthIssue.ACCESSIBILITY -> HealthFix.AccessibilitySettings
        HealthIssue.LISTENER -> HealthFix.NotificationAccess
        HealthIssue.BATTERY -> HealthFix.BatteryExemption
    }
