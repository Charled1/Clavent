package dev.clavent.keepalive

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The jobs of the one consolidated keep-alive heartbeat (perf/keepalive-idle).
 *
 * Every job names its owner condition in [KeepAliveFlags]: a job whose owner is off is never due and never
 * schedules a wake, so an idle phone stays asleep instead of running the former parallel loops. [intervalMs]
 * is the cadence while the owner condition holds; sports overrides its wait per tick (its tick returns the
 * delay, 2/10/30 minutes by what is on).
 */
enum class KeepAliveJob(
    val intervalMs: Long,
) {
    /** Accessibility/notification watchdog (15 s): only while the guard is on or a rebind is pending. */
    WATCHDOG(WATCHDOG_MS),

    /** Futures scan + learning + pending entries (60 s tick): scanning on, entries waiting or positions open. */
    FUTURES(FUTURES_MS),

    /** Daily futures report (ADR-0095): only while a finished day lacks its report or a late result may change one. */
    FUTURES_REPORT(FUTURES_REPORT_MS),

    /** Model-free price alerts (60 s): only while an alert waits. */
    PRICE_ALERTS(PRICE_ALERTS_MS),

    /** Investment prices (5 min): only while the portfolio has live assets. */
    INVEST_PRICES(INVEST_PRICES_MS),

    /** Home-screen widget redraw (5 min): only while a widget is placed. */
    WIDGET(WIDGET_MS),

    /** Night shift check (5 min): only while the night shift is on; the check itself gates 01-06/charging. */
    NIGHT_SHIFT(NIGHT_SHIFT_MS),

    /** Investment notes at 10:00/20:00: checked every 10 min while the portfolio has live assets. */
    INVEST_NOTES(INVEST_NOTES_MS),

    /** Daily screen-memory summary: every 10 min while both memory switches are on; runIfDue gates the day. */
    DIGEST(DIGEST_MS),

    /** Written morning/evening digest: every 10 min while a slot is on; the slot schedule gates the day. */
    WRITTEN_DIGEST(WRITTEN_DIGEST_MS),

    /** Idle-chat auto-archive (hourly while the switch is on). */
    AUTO_ARCHIVE(AUTO_ARCHIVE_MS),

    /** Sports watcher: the tick returns the next wait (2/10/30 min); the floor only seeds the first pass. */
    SPORTS(SPORTS_FLOOR_MS),

    /** Personal archive index (ADR-0073): every 30 min while the opt-in and a picked source hold; the tick itself gates on charging/idle. */
    ARCHIVE_FILES(ARCHIVE_FILES_MS),

    /** Proaktif's look at the user's own days (ADR-0100): every 10 min while Proaktif is on; the mind itself gates the hour and the model. */
    MIND(MIND_MS),

    /** The pay cycle (ADR-0101): fund price, plan reminders and old numbers, hourly while a payday, a fund or a bank line is there. */
    MONEY(MONEY_MS),

    /** Site recipes that stopped working (ADR-0102): looked at every 30 min while one waits; the site API itself spaces the tries. */
    SITE_API(SITE_API_MS),

    /** Goals (ADR-0106): every 10 min while one runs or asks; the look itself gates the hour, the caps and the model. */
    GOALS(GOALS_MS),

    /** The opportunity corner (ADR-0112): every 10 min while it is on or a look runs; the corner itself gates the week. */
    OPPORTUNITY(OPPORTUNITY_MS),

    /** The agent's exam (ADR-0115): every 10 min while a sitting is open or this version still waits for its night. */
    EXAM(EXAM_MS),

    /** Writing a tool by night (ADR-0109): every 10 min while a job of the gap book waits for one; the smith itself gates the hour. */
    OWN_TOOLS(OWN_TOOLS_MS),

    /** A setting an agent changed for a time (ADR-0131): every 10 min while one waits to go back. */
    AREA_SETTINGS(AREA_SETTINGS_MS),

    /** The paired computer (ADR-0149): every minute, so a question of an agent there does not wait for the page to be opened. */
    PC(PC_MS),
}

private const val WATCHDOG_MS = 15_000L
private const val FUTURES_MS = 60_000L
private const val FUTURES_REPORT_MS = 10 * 60_000L
private const val PRICE_ALERTS_MS = 60_000L
private const val INVEST_PRICES_MS = 5 * 60_000L
private const val WIDGET_MS = 5 * 60_000L
private const val NIGHT_SHIFT_MS = 5 * 60_000L
private const val INVEST_NOTES_MS = 10 * 60_000L
private const val DIGEST_MS = 10 * 60_000L
private const val WRITTEN_DIGEST_MS = 10 * 60_000L
private const val AUTO_ARCHIVE_MS = 3_600_000L
private const val SPORTS_FLOOR_MS = 120_000L
private const val ARCHIVE_FILES_MS = 1_800_000L
private const val MIND_MS = 10 * 60_000L
private const val MONEY_MS = 3_600_000L
private const val SITE_API_MS = 1_800_000L
private const val GOALS_MS = 10 * 60_000L
private const val OPPORTUNITY_MS = 10 * 60_000L
private const val EXAM_MS = 10 * 60_000L
private const val OWN_TOOLS_MS = 10 * 60_000L
private const val AREA_SETTINGS_MS = 10 * 60_000L
private const val PC_MS = 60_000L

/** Whether each job's owner condition holds right now; computed by the caller at every heartbeat wake. */
data class KeepAliveFlags(
    val futures: Boolean = false,
    val priceAlerts: Boolean = false,
    val watchdog: Boolean = false,
    val pc: Boolean = false,
    val digest: Boolean = false,
    val writtenDigest: Boolean = false,
    val sports: Boolean = false,
    val widget: Boolean = false,
    val nightShift: Boolean = false,
    val autoArchive: Boolean = false,
    val invest: Boolean = false,
    val archiveFiles: Boolean = false,
    val futuresReport: Boolean = false,
    val mind: Boolean = false,
    val money: Boolean = false,
    val siteApi: Boolean = false,
    val goals: Boolean = false,
    val ownTools: Boolean = false,
    val opportunity: Boolean = false,
    val exam: Boolean = false,
    val areaSettings: Boolean = false,
)

/**
 * Pure due/wake decisions for [KeepAliveJob]s over an injected [clock]: a job is due when its owner condition
 * holds and its interval has passed since it last ran; [nextWakeMs] is the earliest such moment (or
 * [Long.MAX_VALUE] when nothing is enabled, meaning "sleep until a wake version bump").
 */
class KeepAliveSchedule(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lastRunMs = mutableMapOf<KeepAliveJob, Long>()
    private var sportsDelayMs: Long = SPORTS_FLOOR_MS

    fun dueJobs(
        flags: KeepAliveFlags,
        now: Long = clock(),
    ): List<KeepAliveJob> =
        KeepAliveJob.entries.filter { job ->
            enabled(job, flags) && due(job, now)
        }

    fun nextWakeMs(
        flags: KeepAliveFlags,
        now: Long = clock(),
    ): Long {
        var earliest = Long.MAX_VALUE
        for (job in KeepAliveJob.entries) {
            if (!enabled(job, flags)) continue
            val last = lastRunMs[job]
            val wait = if (last == null) 0L else (last + intervalOf(job) - now).coerceAtLeast(0L)
            if (wait < earliest) earliest = wait
        }
        return earliest
    }

    fun markRan(
        job: KeepAliveJob,
        at: Long = clock(),
    ) {
        lastRunMs[job] = at
    }

    /** The sports tick's returned wait replaces the floor until the next tick returns another. */
    fun recordSportsDelay(delayMs: Long) {
        sportsDelayMs = delayMs.coerceAtLeast(0L)
    }

    private fun due(
        job: KeepAliveJob,
        now: Long,
    ): Boolean {
        val last = lastRunMs[job] ?: return true
        return now - last >= intervalOf(job)
    }

    private fun intervalOf(job: KeepAliveJob): Long = if (job == KeepAliveJob.SPORTS) sportsDelayMs else job.intervalMs

    private fun enabled(
        job: KeepAliveJob,
        flags: KeepAliveFlags,
    ): Boolean =
        when (job) {
            KeepAliveJob.WATCHDOG -> flags.watchdog
            KeepAliveJob.FUTURES -> flags.futures
            KeepAliveJob.FUTURES_REPORT -> flags.futuresReport
            KeepAliveJob.PRICE_ALERTS -> flags.priceAlerts
            KeepAliveJob.INVEST_PRICES -> flags.invest
            KeepAliveJob.WIDGET -> flags.widget
            KeepAliveJob.NIGHT_SHIFT -> flags.nightShift
            KeepAliveJob.INVEST_NOTES -> flags.invest
            KeepAliveJob.DIGEST -> flags.digest
            KeepAliveJob.WRITTEN_DIGEST -> flags.writtenDigest
            KeepAliveJob.AUTO_ARCHIVE -> flags.autoArchive
            KeepAliveJob.SPORTS -> flags.sports
            KeepAliveJob.ARCHIVE_FILES -> flags.archiveFiles
            KeepAliveJob.MIND -> flags.mind
            KeepAliveJob.MONEY -> flags.money
            KeepAliveJob.SITE_API -> flags.siteApi
            KeepAliveJob.GOALS -> flags.goals
            KeepAliveJob.OWN_TOOLS -> flags.ownTools
            KeepAliveJob.AREA_SETTINGS -> flags.areaSettings
            KeepAliveJob.OPPORTUNITY -> flags.opportunity
            KeepAliveJob.EXAM -> flags.exam
            KeepAliveJob.PC -> flags.pc
        }
}

/**
 * Runs [tick] (which returns the milliseconds until it next needs to run, or [Long.MAX_VALUE] when idle),
 * then suspends until that wait passes or [wakeVersion] changes — never polling. A wake bump while a timed
 * wait is pending re-evaluates at once, so enabling a feature (or creating an alert) takes effect without
 * waiting for the interval.
 */
suspend fun gatedLoop(
    wakeVersion: StateFlow<Int>,
    tick: suspend () -> Long,
) {
    while (true) {
        currentCoroutineContext().ensureActive()
        val waitMs = tick()
        val seen = wakeVersion.value
        if (waitMs == Long.MAX_VALUE) {
            wakeVersion.first { it != seen }
        } else {
            withTimeoutOrNull(waitMs.coerceAtLeast(0L)) { wakeVersion.first { it != seen } }
        }
    }
}
