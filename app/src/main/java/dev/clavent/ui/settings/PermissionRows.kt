package dev.clavent.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateRow

/**
 * A permission as one row of the setup wizard's card: what it is for, then "İzin verildi" or the button that grants it.
 * [inset] is off where the surrounding card already pads.
 */
@Composable
internal fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    icon: ImageVector? = null,
    divider: Boolean = false,
    inset: Boolean = true,
    onGrant: () -> Unit,
) {
    StateRow(title, desc, icon, divider = divider, inset = inset) {
        if (granted) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Icon(CpIcons.Check, null, Modifier.size(16.dp), tint = Cp.colors.success)
                Text(stringResource(R.string.granted), style = MaterialTheme.typography.labelLarge, color = Cp.colors.success)
            }
        } else {
            StitchPill(stringResource(R.string.go_grant), onGrant)
        }
    }
}

/** A permission of the phone as a plain line: what it is for, whether it is given, and the way to give it. */
@Composable
internal fun PermissionLine(
    title: String,
    desc: String,
    granted: Boolean,
    last: Boolean = false,
    onGrant: () -> Unit,
) = PlainState(
    title,
    stringResource(if (granted) R.string.granted else R.string.control_not_granted),
    warn = !granted,
    detail = desc,
    action = if (granted) null else stringResource(R.string.go_grant),
    last = last,
    onAction = onGrant,
)

/**
 * The accessibility permission in its three states: bound shows granted, suspended (enabled
 * but unbound by another tool) explains itself with no settings trip, off offers the grant.
 */
@Composable
internal fun AccessibilityRow(state: AccessibilityState) {
    val context = LocalContext.current
    if (state == AccessibilityState.ENABLED_NOT_BOUND) {
        PlainState(stringResource(R.string.perm_a11y), stringResource(R.string.a11y_suspended), warn = false)
    } else {
        PermissionLine(stringResource(R.string.perm_a11y), stringResource(R.string.perm_a11y_desc), state == AccessibilityState.BOUND) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }
}

@Composable
internal fun ListenerRow(granted: Boolean) {
    val context = LocalContext.current
    PermissionLine(stringResource(R.string.perm_listener), stringResource(R.string.perm_listener_desc), granted) {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

@Composable
internal fun BatteryRow(granted: Boolean) {
    val context = LocalContext.current
    // Setup's step card pads its own content.
    PermissionRow(stringResource(R.string.keep_alive_battery), stringResource(R.string.keep_alive_battery_desc), granted, inset = false) {
        // Exemption dialog first, then the battery list, then this app's info page.
        startFirstSpec(context, batteryExemptionSpecs(context.packageName))
    }
}

/** A settings intent described without Android types, so the fallback chain is unit-testable. */
internal data class NavIntentSpec(
    val action: String? = null,
    val data: String? = null,
    val componentPackage: String? = null,
    val componentClass: String? = null,
)

/** Battery exemption screen, then the battery settings list, then this app's info page. */
internal fun batteryExemptionSpecs(packageName: String): List<NavIntentSpec> =
    listOf(
        NavIntentSpec(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName"),
        NavIntentSpec(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        appDetailsSpec(packageName),
    )

/** This app's info page: where HyperOS keeps autostart, battery saver and the recents lock. */
internal fun appDetailsSpec(packageName: String): NavIntentSpec =
    NavIntentSpec(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName")

/** HyperOS/MIUI autostart screen when present, otherwise this app's info page. */
internal fun autostartSpecs(packageName: String): List<NavIntentSpec> =
    listOf(
        NavIntentSpec(
            componentPackage = "com.miui.securitycenter",
            componentClass = "com.miui.permcenter.autostart.AutoStartManagementActivity",
        ),
        appDetailsSpec(packageName),
    )

/** Opens the first spec the system accepts; each failed attempt falls through to the next. */
internal fun startFirstSpec(
    context: Context,
    specs: List<NavIntentSpec>,
) {
    for (spec in specs) {
        val intent = Intent(spec.action)
        spec.data?.let { intent.data = Uri.parse(it) }
        if (spec.componentPackage != null && spec.componentClass != null) {
            intent.component = ComponentName(spec.componentPackage, spec.componentClass)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

@Composable
internal fun AutostartButton() {
    val context = LocalContext.current
    CpButton(stringResource(R.string.keep_alive_autostart), onClick = { openAutostart(context) }, primary = false)
}

/** HyperOS/MIUI autostart screen when present, otherwise the app's info page. */
internal fun openAutostart(context: Context) = startFirstSpec(context, autostartSpecs(context.packageName))
