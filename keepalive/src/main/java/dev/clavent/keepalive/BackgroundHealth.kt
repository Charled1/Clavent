package dev.clavent.keepalive

import android.content.Context

/** P0-07: what the "Arka plan sağlığı" card checks, in display order. */
enum class BackgroundHealthCheck { BATTERY, AUTOSTART, KEEPALIVE_SERVICE, PHANTOM_KILLER, LAST_RUN }

/**
 * OK = nothing to do; ACTION_NEEDED = read as wrong; UNKNOWN = could not be read (never shown as OK);
 * FAILED = a start was attempted and refused, so the card shows the failure and offers a retry.
 */
enum class BackgroundHealthStatus { OK, ACTION_NEEDED, UNKNOWN, FAILED }

/** The one fix each non-healthy row offers; the UI turns it into an intent (or a service start). */
enum class BackgroundHealthFix { NONE, BATTERY_SETTINGS, AUTOSTART, START_KEEPALIVE, APP_DETAILS }

/** Device facts the card read; booleans are null when the fact cannot be read on this device. */
data class BackgroundHealthInputs(
    val batteryUnrestricted: Boolean,
    /** HyperOS exposes no API for autostart, so this is null there: the card shows a hint, not a verdict. */
    val autostartOn: Boolean?,
    val keepAliveRunning: Boolean,
    /** True only when `settings_enable_monitor_phantom_procs` read back as off; null when unreadable. */
    val phantomKillerOff: Boolean?,
    /** Newest scheduled run (tasks + connectors), epoch ms; 0 when nothing ever ran. */
    val lastRunAtMs: Long,
    /** True when the last keep-alive start was refused; an existing instance does not make this OK. */
    val keepAliveStartFailed: Boolean = false,
)

data class BackgroundHealthRow(
    val check: BackgroundHealthCheck,
    val status: BackgroundHealthStatus,
    val fix: BackgroundHealthFix,
)

object BackgroundHealth {
    /** Every check, in card order, with exactly one fix on each non-OK row. */
    fun decide(i: BackgroundHealthInputs): List<BackgroundHealthRow> =
        listOf(battery(i), autostart(i), keepAliveService(i), phantomKiller(i), lastRun(i))

    private fun battery(i: BackgroundHealthInputs): BackgroundHealthRow {
        val ok = i.batteryUnrestricted
        return row(
            BackgroundHealthCheck.BATTERY,
            if (ok) BackgroundHealthStatus.OK else BackgroundHealthStatus.ACTION_NEEDED,
            if (ok) BackgroundHealthFix.NONE else BackgroundHealthFix.BATTERY_SETTINGS,
        )
    }

    private fun autostart(i: BackgroundHealthInputs): BackgroundHealthRow {
        val status =
            when (i.autostartOn) {
                true -> BackgroundHealthStatus.OK
                false -> BackgroundHealthStatus.ACTION_NEEDED
                null -> BackgroundHealthStatus.UNKNOWN
            }
        val fix = if (i.autostartOn == true) BackgroundHealthFix.NONE else BackgroundHealthFix.AUTOSTART
        return row(BackgroundHealthCheck.AUTOSTART, status, fix)
    }

    private fun keepAliveService(i: BackgroundHealthInputs): BackgroundHealthRow {
        val ok = i.keepAliveRunning && !i.keepAliveStartFailed
        val status =
            when {
                i.keepAliveStartFailed -> BackgroundHealthStatus.FAILED
                ok -> BackgroundHealthStatus.OK
                else -> BackgroundHealthStatus.ACTION_NEEDED
            }
        return row(
            BackgroundHealthCheck.KEEPALIVE_SERVICE,
            status,
            if (ok) BackgroundHealthFix.NONE else BackgroundHealthFix.START_KEEPALIVE,
        )
    }

    private fun phantomKiller(i: BackgroundHealthInputs): BackgroundHealthRow {
        val status =
            when (i.phantomKillerOff) {
                true -> BackgroundHealthStatus.OK
                false -> BackgroundHealthStatus.ACTION_NEEDED
                null -> BackgroundHealthStatus.UNKNOWN
            }
        val fix = if (i.phantomKillerOff == true) BackgroundHealthFix.NONE else BackgroundHealthFix.APP_DETAILS
        return row(BackgroundHealthCheck.PHANTOM_KILLER, status, fix)
    }

    private fun lastRun(i: BackgroundHealthInputs): BackgroundHealthRow {
        val ran = i.lastRunAtMs > 0L
        return row(
            BackgroundHealthCheck.LAST_RUN,
            if (ran) BackgroundHealthStatus.OK else BackgroundHealthStatus.UNKNOWN,
            if (ran) BackgroundHealthFix.NONE else BackgroundHealthFix.START_KEEPALIVE,
        )
    }

    private fun row(
        check: BackgroundHealthCheck,
        status: BackgroundHealthStatus,
        fix: BackgroundHealthFix,
    ) = BackgroundHealthRow(check, status, fix)

    /** The newest run wins; 0 (never) when no task or connector ever ran. */
    fun lastRunOf(
        taskRunTimesMs: List<Long>,
        lastConnectorRunMs: Long,
    ): Long = maxOf(0L, lastConnectorRunMs, taskRunTimesMs.maxOrNull() ?: 0L)

    /**
     * Parses `settings get global settings_enable_monitor_phantom_procs`: only an explicit
     * false/0 means the killer is off; anything unreadable stays null (unknown), never OK.
     */
    fun phantomKillerOff(raw: String?): Boolean? =
        when (raw?.trim()?.lowercase()) {
            "false", "0" -> true
            "true", "1" -> false
            else -> null
        }
}

/**
 * When a connector last ran, kept on this device: connectors persist no run time of their
 * own, so KeepAliveService stamps each connector step here. Tasks already store lastRunAt.
 */
class BackgroundRunStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordConnectorRun(atMs: Long) {
        prefs.edit().putLong(KEY_LAST_CONNECTOR_RUN, atMs).apply()
    }

    fun lastConnectorRun(): Long = prefs.getLong(KEY_LAST_CONNECTOR_RUN, 0L)

    companion object {
        const val PREFS = "background_health"
        const val KEY_LAST_CONNECTOR_RUN = "last_connector_run_ms"
    }
}
