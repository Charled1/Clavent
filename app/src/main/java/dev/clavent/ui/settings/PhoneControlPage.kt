package dev.clavent.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.settings.AppSettings
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.currentAccessibilityState
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.setup.SelfAdbPairingNotifier
import dev.clavent.ui.setup.selfAdbFallbackEntry
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

private const val PERMISSIONS_REQUEST_CODE = 7

/** The ways an Android command can run: the choice, its word in the sentence and its name among the choices. */
internal val BACKENDS =
    listOf(
        Triple(PrivilegedBackendChoice.SHIZUKU_ONLY, R.string.control_by_shizuku, R.string.settings_privileged_backend_shizuku),
        Triple(PrivilegedBackendChoice.SELF_ADB_ONLY, R.string.control_by_own, R.string.settings_privileged_backend_self_adb),
        Triple(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST, R.string.control_by_both, R.string.settings_privileged_backend_both),
    )

/** [choice] as the word of a sentence. */
internal fun backendWord(choice: PrivilegedBackendChoice): Int = BACKENDS.first { it.first == choice }.second

/** What the phone has given so far; the opening sentence names what is still missing. */
internal data class PhoneGiven(
    val shizuku: Boolean,
    val ownLink: Boolean,
    val accessibility: AccessibilityState,
    val listener: Boolean,
    val battery: Boolean,
)

/**
 * What stands between the agent and the phone, as words for a sentence. A command way counts as missing only when none
 * of the allowed ways works; accessibility held by another tool comes back by itself and is not asked for.
 */
internal fun phoneMissing(
    given: PhoneGiven,
    choice: PrivilegedBackendChoice,
): List<Int> {
    val commands = (choice.allowsShizuku && given.shizuku) || (choice.includesSelfAdb && given.ownLink)
    return listOfNotNull(
        R.string.control_miss_screen.takeIf { given.accessibility == AccessibilityState.OFF },
        (if (choice.allowsShizuku) R.string.control_miss_shizuku else R.string.control_miss_own).takeIf { !commands },
        R.string.control_miss_listener.takeIf { !given.listener },
        R.string.control_miss_battery.takeIf { !given.battery },
    )
}

/**
 * Bütün bağlantılar (maketler-13): what is missing and which way commands run in one sentence, the five ways drawn, and
 * behind one row each the connections, the permissions, the background, what the agent may use and the order it tries
 * things in.
 */
@Composable
fun PhoneControlPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    resumed: Int,
) {
    val context = LocalContext.current
    val choice by app.settings.privilegedBackend.collectAsState()
    val bound by PhoneAccessibilityService.boundFlow.collectAsState()
    val shizuku by ShizukuShell.state.collectAsState()
    val link by SelfAdbLink.state.collectAsState()
    val linkOn by SelfAdbLink.enabled.collectAsState()
    val model by app.settings.dshModel.collectAsState()
    val health = rememberHealthInputs(resumed).copy(engineReady = !app.dshEngine.crashGuard.isTripped())
    val a11y = remember(resumed, bound) { context.currentAccessibilityState() }
    val listener = remember(resumed) { NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) }
    val given = PhoneGiven(shizuku == ShizukuState.READY, linkOn && link == SelfAdbState.PAIRED, a11y, listener, health.batteryUnrestricted)
    Column {
        PhoneSaid(phoneMissing(given, choice), choice) { option -> app.settings.setPrivilegedBackend(option) }
        LinksDrawing(linkLines(health, model), Modifier.padding(vertical = Space.lg))
        PlainDoor(stringResource(R.string.setup_reopen), stringResource(R.string.setup_reopen_desc)) { onNavigate(Destination.SETUP) }
        PlainFold(
            stringResource(R.string.phone_connections),
            stringResource(R.string.control_links_text),
            holds = listOf(R.string.perm_a11y, R.string.perm_listener, R.string.phone_usage_access, R.string.settings_privileged_backend_shizuku).map { stringResource(it) },
        ) {
            ShizukuCard(context.packageName)
            if (choice.includesSelfAdb) SelfAdbConnectionCard(link, linkOn) { SelfAdbPairingNotifier.show(context) }
            AccessibilityRow(a11y)
            ListenerRow(listener)
            UsageAccessRow(resumed)
            if (choice.includesSelfAdb) {
                DiagFold(stringResource(R.string.control_own_settings), stringResource(R.string.control_own_settings_desc), last = true) {
                    selfAdbFallbackEntry()
                }
            }
        }
        PermissionsExtras(context, resumed)
        PlainFold(
            stringResource(R.string.set_background),
            stringResource(R.string.bg_health_desc),
            holds = listOf(R.string.bg_health_battery, R.string.bg_health_autostart, R.string.guard_a11y).map { stringResource(it) },
        ) {
            backgroundHealthCard(app, resumed)
            BackgroundByHand(app, context)
        }
        Capabilities(app, a11y, listener, shizuku == ShizukuState.READY)
        PlainFold(stringResource(R.string.phone_layer_header), last = true, holds = listOf(stringResource(R.string.phone_layer_order))) { LayerOrder() }
    }
}

/** What is missing, and the way Android commands run; that word asks for the three ways. */
@Composable
internal fun PhoneSaid(
    missing: List<Int>,
    choice: PrivilegedBackendChoice,
    onChoice: (PrivilegedBackendChoice) -> Unit,
) {
    val title = stringResource(R.string.settings_privileged_backend)
    val sought =
        LocalSettingsFocus.current.let { focus ->
            focus == title || focus == stringResource(R.string.settings_privileged_backend_self_adb) ||
                focus == stringResource(R.string.settings_privileged_backend_both)
        }
    var asking by rememberSaveable { mutableStateOf(sought) }
    val standing =
        if (missing.isEmpty()) {
            stringResource(R.string.control_all_there)
        } else {
            stringResource(R.string.control_missing, missing.map { stringResource(it) }.joinToString(", "))
        }
    PageSaid(
        listOf(said("$standing ${stringResource(R.string.control_by)}", stringResource(backendWord(choice))) { asking = true }),
        Modifier.searchAnchor(title),
    )
    if (asking) {
        AskSheet(stringResource(R.string.links_ask_backend), { asking = false }) {
            BackendWays(choice) {
                asking = false
                onChoice(it)
            }
        }
    }
}

/** The permissions the connections do not cover: overlay, app notifications, files. */
@Composable
private fun PermissionsExtras(
    context: Context,
    resumed: Int,
) {
    val overlay = remember(resumed) { Settings.canDrawOverlays(context) }
    val notifications = remember(resumed) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val files =
        remember(resumed) { context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED }
    PlainFold(
        stringResource(R.string.set_permissions),
        stringResource(R.string.control_rights_text),
        holds = listOf(R.string.perm_overlay, R.string.perm_notifications, R.string.perm_files).map { stringResource(it) },
    ) {
        PermissionLine(stringResource(R.string.perm_overlay), stringResource(R.string.perm_overlay_desc), overlay) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        }
        PermissionLine(stringResource(R.string.perm_notifications), stringResource(R.string.perm_notifications_desc), notifications) {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
        PermissionLine(stringResource(R.string.perm_files), stringResource(R.string.perm_files_desc), files, last = true) {
            (context as? Activity)?.requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                PERMISSIONS_REQUEST_CODE,
            )
        }
        MoneyNote(stringResource(R.string.a11y_restricted_hint))
    }
}

/** What the live lines above cannot check: the HyperOS steps by hand, and the guard that keeps accessibility on. */
@Composable
private fun BackgroundByHand(
    app: ClaventApp,
    context: Context,
) {
    PlainDoor(stringResource(R.string.keep_alive_app_info), stringResource(R.string.keep_alive_hyperos)) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }
    val guard by app.settings.guardA11y.collectAsState()
    PlainSwitch(stringResource(R.string.guard_a11y), stringResource(R.string.guard_a11y_desc), guard, last = true) { app.settings.setGuardA11y(it) }
}

@Composable
private fun Capabilities(
    app: ClaventApp,
    a11y: AccessibilityState,
    listener: Boolean,
    shizuku: Boolean,
) {
    val disabled by app.settings.disabledGroups.collectAsState()
    PlainFold(stringResource(R.string.set_capabilities), stringResource(R.string.set_capabilities_desc)) {
        AppSettings.GROUPS.forEach { g ->
            PlainSwitch(groupTitle(g), groupDesc(g), g !in disabled, last = true) { app.settings.setGroupEnabled(g, it) }
            // The switch only allows the tools; say when the phone has not given what they need (B.11a).
            capabilityMissing(g, g !in disabled, a11y, shizuku, listener)?.let { missing -> CapabilityMissing(missing, g) }
            if (g != AppSettings.GROUPS.last()) HorizontalDivider(color = Cp.colors.border)
        }
    }
}

/** What the phone has not given a group that is switched on, with the way to give it. */
@Composable
private fun CapabilityMissing(
    missing: Int,
    group: String,
) {
    val context = LocalContext.current
    val suspended = missing == R.string.a11y_suspended
    Text(
        stringResource(missing),
        Modifier.padding(bottom = if (suspended) Space.md else 0.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (suspended) Cp.colors.labelSecondary else Cp.colors.warn,
    )
    if (!suspended) {
        DiagGo(
            stringResource(R.string.grp_fix),
            onClick = {
                context.startActivity(
                    Intent(if (group == "notify") Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS else Settings.ACTION_ACCESSIBILITY_SETTINGS),
                )
            },
        )
    }
}

@Composable
private fun groupTitle(g: String) =
    stringResource(
        when (g) {
            "screen" -> R.string.grp_screen
            "apps" -> R.string.grp_apps
            "notify" -> R.string.grp_notify
            "automation" -> R.string.grp_automation
            "memory" -> R.string.grp_memory
            else -> R.string.grp_system
        },
    )

@Composable
private fun groupDesc(g: String) =
    stringResource(
        when (g) {
            "screen" -> R.string.grp_screen_desc
            "apps" -> R.string.grp_apps_desc
            "notify" -> R.string.grp_notify_desc
            "automation" -> R.string.grp_automation_desc
            "memory" -> R.string.grp_memory_desc
            else -> R.string.grp_system_desc
        },
    )
