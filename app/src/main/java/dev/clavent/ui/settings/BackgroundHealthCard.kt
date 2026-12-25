package dev.clavent.ui.settings

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.keepalive.BackgroundHealth
import dev.clavent.keepalive.BackgroundHealthCheck
import dev.clavent.keepalive.BackgroundHealthFix
import dev.clavent.keepalive.BackgroundHealthInputs
import dev.clavent.keepalive.BackgroundHealthRow
import dev.clavent.keepalive.BackgroundHealthStatus
import dev.clavent.keepalive.BackgroundRunStore
import dev.clavent.keepalive.KeepAliveService
import java.text.DateFormat
import java.util.Date

/** The global setting the phantom-process killer reads (see ADR-0005); set via Shizuku only. */
private const val PHANTOM_KEY = "settings_enable_monitor_phantom_procs"

/**
 * P0-07: live background checks as plain lines, each with one fix action, and when a scheduled job last ran. Decisions are pure ([BackgroundHealth.decide], unit-tested in :keepalive);
 * this composable only reads the device and opens the matching settings screens.
 * Re-mounted by the settings owner; re-reads whenever [resumed] ticks or tasks change.
 */
@Composable
internal fun backgroundHealthCard(
    app: ClaventApp,
    resumed: Int,
) {
    val context = LocalContext.current
    val tasks by app.tasks.tasks.collectAsState()
    val serviceLive by KeepAliveService.live.collectAsState()
    val serviceStartFailed by KeepAliveService.startFailed.collectAsState()
    val inputs =
        remember(resumed, tasks, serviceLive, serviceStartFailed) {
            val power = context.getSystemService(PowerManager::class.java)
            BackgroundHealthInputs(
                batteryUnrestricted = power?.isIgnoringBatteryOptimizations(context.packageName) == true,
                // HyperOS exposes no autostart state to apps: always the hint row, never a verdict.
                autostartOn = null,
                keepAliveRunning = serviceLive,
                keepAliveStartFailed = serviceStartFailed,
                phantomKillerOff =
                    BackgroundHealth.phantomKillerOff(
                        runCatching { Settings.Global.getString(context.contentResolver, PHANTOM_KEY) }.getOrNull(),
                    ),
                lastRunAtMs =
                    BackgroundHealth.lastRunOf(
                        tasks.map { it.lastRunAt },
                        BackgroundRunStore(context).lastConnectorRun(),
                    ),
            )
        }
    val rows = remember(inputs) { BackgroundHealth.decide(inputs) }
    val lastRunText =
        remember(inputs.lastRunAtMs) {
            if (inputs.lastRunAtMs > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(inputs.lastRunAtMs))
            } else {
                null
            }
        }

    rows.filterNot { it.check == BackgroundHealthCheck.LAST_RUN }.forEach { row ->
        BackgroundHealthLine(row, lastRunText) { onFix(context, row.fix) }
    }
    rows.firstOrNull { it.check == BackgroundHealthCheck.LAST_RUN }?.let { last ->
        PlainLine(stringResource(R.string.bg_health_last_run), lastRunText ?: statusText(last, null))
    }
}

private fun onFix(
    context: Context,
    fix: BackgroundHealthFix,
) {
    val pkg = context.packageName
    when (fix) {
        BackgroundHealthFix.BATTERY_SETTINGS -> startFirstSpec(context, batteryExemptionSpecs(pkg))
        BackgroundHealthFix.AUTOSTART -> openAutostart(context)
        BackgroundHealthFix.START_KEEPALIVE ->
            if (!KeepAliveService.start(context)) {
                startFirstSpec(context, listOf(appDetailsSpec(pkg)))
            }
        BackgroundHealthFix.APP_DETAILS -> startFirstSpec(context, listOf(appDetailsSpec(pkg)))
        BackgroundHealthFix.NONE -> Unit
    }
}

@Composable
internal fun BackgroundHealthLine(
    row: BackgroundHealthRow,
    lastRunText: String?,
    onFix: () -> Unit,
) {
    val fixLabel =
        when {
            row.check == BackgroundHealthCheck.KEEPALIVE_SERVICE && row.status == BackgroundHealthStatus.FAILED ->
                R.string.bg_health_service_retry
            row.fix == BackgroundHealthFix.START_KEEPALIVE -> R.string.bg_health_service_start
            row.fix == BackgroundHealthFix.AUTOSTART -> R.string.bg_health_autostart_open
            row.fix == BackgroundHealthFix.BATTERY_SETTINGS -> R.string.health_fix
            row.fix == BackgroundHealthFix.APP_DETAILS -> R.string.keep_alive_app_info
            else -> R.string.health_fix
        }
    PlainState(
        stringResource(titleRes(row.check)),
        statusText(row, lastRunText),
        warn = row.status == BackgroundHealthStatus.ACTION_NEEDED || row.status == BackgroundHealthStatus.FAILED,
        detail = if (row.check == BackgroundHealthCheck.PHANTOM_KILLER) stringResource(R.string.bg_health_phantom_desc) else null,
        action = if (row.fix != BackgroundHealthFix.NONE) stringResource(fixLabel) else null,
        onAction = onFix,
    )
}

private fun titleRes(check: BackgroundHealthCheck): Int =
    when (check) {
        BackgroundHealthCheck.BATTERY -> R.string.bg_health_battery
        BackgroundHealthCheck.AUTOSTART -> R.string.bg_health_autostart
        BackgroundHealthCheck.KEEPALIVE_SERVICE -> R.string.bg_health_service
        BackgroundHealthCheck.PHANTOM_KILLER -> R.string.bg_health_phantom
        BackgroundHealthCheck.LAST_RUN -> R.string.bg_health_last_run
    }

private fun batteryStatusRes(status: BackgroundHealthStatus): Int = if (status == BackgroundHealthStatus.OK) R.string.bg_health_battery_ok else R.string.bg_health_battery_action

private fun autostartStatusRes(status: BackgroundHealthStatus): Int =
    when (status) {
        BackgroundHealthStatus.OK -> R.string.bg_health_autostart_ok
        BackgroundHealthStatus.ACTION_NEEDED -> R.string.bg_health_autostart_off
        BackgroundHealthStatus.UNKNOWN -> R.string.bg_health_autostart_unknown
        BackgroundHealthStatus.FAILED -> R.string.bg_health_autostart_off
    }

private fun serviceStatusRes(status: BackgroundHealthStatus): Int =
    when (status) {
        BackgroundHealthStatus.OK -> R.string.bg_health_service_on
        BackgroundHealthStatus.FAILED -> R.string.bg_health_service_failed
        else -> R.string.bg_health_service_off
    }

private fun phantomStatusRes(status: BackgroundHealthStatus): Int =
    when (status) {
        BackgroundHealthStatus.OK -> R.string.bg_health_phantom_off
        BackgroundHealthStatus.ACTION_NEEDED -> R.string.bg_health_phantom_on
        BackgroundHealthStatus.UNKNOWN -> R.string.bg_health_phantom_unknown
        BackgroundHealthStatus.FAILED -> R.string.bg_health_phantom_on
    }

private fun statusRes(row: BackgroundHealthRow): Int =
    when (row.check) {
        BackgroundHealthCheck.BATTERY -> batteryStatusRes(row.status)
        BackgroundHealthCheck.AUTOSTART -> autostartStatusRes(row.status)
        BackgroundHealthCheck.KEEPALIVE_SERVICE -> serviceStatusRes(row.status)
        BackgroundHealthCheck.PHANTOM_KILLER -> phantomStatusRes(row.status)
        BackgroundHealthCheck.LAST_RUN -> R.string.bg_health_never
    }

@Composable
private fun statusText(
    row: BackgroundHealthRow,
    lastRunText: String?,
): String =
    if (row.check == BackgroundHealthCheck.LAST_RUN && lastRunText != null) {
        stringResource(R.string.bg_health_last_run_at, lastRunText)
    } else {
        stringResource(statusRes(row))
    }
