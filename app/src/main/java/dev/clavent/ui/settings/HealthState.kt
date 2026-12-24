package dev.clavent.ui.settings

import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import dev.clavent.settings.HealthInputs
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.PhoneAccessibilityService

/** Reads what the health band needs from the device; re-read whenever [resumed] changes (the screen came back). */
@Composable
fun rememberHealthInputs(resumed: Int): HealthInputs {
    val context = LocalContext.current
    val shizuku by ShizukuShell.state.collectAsState()
    val bound by PhoneAccessibilityService.boundFlow.collectAsState()
    LaunchedEffect(resumed) { ShizukuShell.refresh() }
    return remember(resumed, shizuku, bound) {
        val a11yState =
            dev.clavent.tools.screen.accessibilityState(PhoneAccessibilityService.enabledInSettings(), bound)
        HealthInputs(
            engineReady = true,
            accessibility = a11yState == dev.clavent.tools.screen.AccessibilityState.BOUND,
            a11ySuspended = a11yState == dev.clavent.tools.screen.AccessibilityState.ENABLED_NOT_BOUND,
            privileged = shizuku == ShizukuState.READY,
            shizuku =
                dev.clavent.setup.shizukuSetup(
                    dev.clavent.setup.SetupLinks.isShizukuInstalled { context.packageManager.getLaunchIntentForPackage(it) != null },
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
    issue: dev.clavent.settings.HealthIssue,
    shizuku: dev.clavent.setup.ShizukuSetup = dev.clavent.setup.ShizukuSetup.NOT_RUNNING,
): Int =
    when (issue) {
        dev.clavent.settings.HealthIssue.PRIVILEGED ->
            when (shizuku) {
                dev.clavent.setup.ShizukuSetup.NOT_INSTALLED -> dev.clavent.R.string.health_shizuku_missing
                dev.clavent.setup.ShizukuSetup.NO_PERMISSION -> dev.clavent.R.string.health_shizuku_permission
                dev.clavent.setup.ShizukuSetup.UNSUPPORTED -> dev.clavent.R.string.health_shizuku_unsupported
                dev.clavent.setup.ShizukuSetup.NOT_RUNNING, dev.clavent.setup.ShizukuSetup.READY -> dev.clavent.R.string.health_privileged
            }
        dev.clavent.settings.HealthIssue.ENGINE -> dev.clavent.R.string.health_engine
        dev.clavent.settings.HealthIssue.ACCESSIBILITY -> dev.clavent.R.string.health_a11y
        dev.clavent.settings.HealthIssue.LISTENER -> dev.clavent.R.string.health_listener
        dev.clavent.settings.HealthIssue.BATTERY -> dev.clavent.R.string.health_battery
    }

/** Where "Fix" takes the user: the system accessibility screen, or the Settings page that can solve it. */
fun healthFix(
    issue: dev.clavent.settings.HealthIssue,
    shizuku: dev.clavent.setup.ShizukuSetup = dev.clavent.setup.ShizukuSetup.UNSUPPORTED,
): HealthFix =
    when (issue) {
        dev.clavent.settings.HealthIssue.PRIVILEGED ->
            when (shizuku) {
                dev.clavent.setup.ShizukuSetup.NOT_INSTALLED -> HealthFix.Url(dev.clavent.setup.SetupLinks.SHIZUKU_NEXT_RELEASES)
                dev.clavent.setup.ShizukuSetup.NOT_RUNNING -> HealthFix.OpenShizuku
                dev.clavent.setup.ShizukuSetup.NO_PERMISSION -> HealthFix.ShizukuPermission
                dev.clavent.setup.ShizukuSetup.UNSUPPORTED, dev.clavent.setup.ShizukuSetup.READY -> HealthFix.Page(SettingsPage.PHONE_CONTROL)
            }
        dev.clavent.settings.HealthIssue.ENGINE -> HealthFix.Page(SettingsPage.DIAGNOSTICS)
        dev.clavent.settings.HealthIssue.ACCESSIBILITY -> HealthFix.AccessibilitySettings
        dev.clavent.settings.HealthIssue.LISTENER -> HealthFix.NotificationAccess
        dev.clavent.settings.HealthIssue.BATTERY -> HealthFix.BatteryExemption
    }
