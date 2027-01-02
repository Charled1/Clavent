package dev.clavent.keepalive

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.BatteryManager
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import dev.clavent.ClaventApp
import dev.clavent.archivefiles.indexArchiveFilesNow
import dev.clavent.diag.DiagLog
import dev.clavent.futures.FuturesNotifier
import dev.clavent.futures.Kind
import dev.clavent.futures.LearningLoop
import dev.clavent.futures.PriceAlertWatcher
import dev.clavent.futures.Scanner
import dev.clavent.futures.StrategyWorkshop
import dev.clavent.invest.AssetClass
import dev.clavent.memory.ArchiveIndexing
import dev.clavent.perf.PerfMath
import dev.clavent.perf.recordBatterySample
import dev.clavent.quick.ClaventWidget
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.siteapi.AndroidSiteApi
import dev.clavent.siteapi.repairSiteRecipes
import dev.clavent.sports.SharedKv
import dev.clavent.sports.SportsNotifier
import dev.clavent.sports.SportsWatcher
import dev.clavent.tools.notify.PhoneNotificationListener
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

private const val ARCHIVE_DAYS = 30
private const val IDLE_RECHECK_MS = 5 * 60_000L
private const val SPORTS_FALLBACK_MS = 10 * 60_000L
private const val WATCHDOG_SETTLE_MS = 3_000L

/** The workers the consolidated heartbeat drives, built once in [KeepAliveService.startKeepAliveLoops]. */
private class LoopWorkers(
    val scanner: Scanner,
    val learning: LearningLoop,
    val priceWatcher: PriceAlertWatcher,
    val sportsWatcher: SportsWatcher,
)

/**
 * The one consolidated heartbeat (perf/keepalive-idle): futures scan/learning/pending entries, price
 * alerts, investment prices and notes, the widget, the night shift, auto-archive, the daily digest, the
 * sports watcher and the a11y/notification watchdog. Each job runs only while its owner condition in
 * [KeepAliveFlags] holds (see [keepAliveFlags]), on its own interval; a version bump on any settings,
 * chat or task flow below re-evaluates at once, and the 5-minute cap bounds idle re-evaluation. The
 * midnight snapshot and the status notification keep their own event-timed loops in onCreate.
 */
internal fun KeepAliveService.startKeepAliveLoops(
    app: ClaventApp,
    scanner: Scanner,
    learning: LearningLoop,
) {
    val schedule = KeepAliveSchedule()
    val wakeVersion = MutableStateFlow(0)
    // Price alerts (PriceAlerts.kt): model-free, the public mark price once a minute while any alert waits.
    val priceNotifier = FuturesNotifier(this@startKeepAliveLoops)
    val priceWatcher =
        PriceAlertWatcher(priceAlerts, { s ->
            withContext(Dispatchers.IO) { app.futures.client.markPrice(s) }
        }) { a, p ->
            priceNotifier.priceAlert(a, p)
        }
    // Sports watcher (ADR-0046): alerts, the favourite team's cards and the lock-screen live score.
    val sportsWatcher =
        SportsWatcher(
            app.sports,
            SharedKv(this@startKeepAliveLoops),
            SportsNotifier(this@startKeepAliveLoops, app.proactiveFeed),
            onDash = { g -> dashMatch = g?.let(::matchLine) },
            dashOwnsMatch = { app.dashPrefs.get().match },
        )
    val workers = LoopWorkers(scanner, learning, priceWatcher, sportsWatcher)
    // Any of these changing can enable a job or make one due now (no polling anywhere).
    val wakes: List<Flow<*>> =
        listOf(
            app.settings.guardA11y,
            app.settings.memoryEnabled,
            app.settings.memoryDigest,
            app.settings.digest.enabled,
            app.settings.digest.morningOn,
            app.settings.digest.eveningOn,
            app.settings.autoArchive,
            app.settings.archiveFilesEnabled,
            app.settings.archiveFilesCamera,
            app.settings.archiveFilesScreenshots,
            app.settings.archiveFilesPdfFolder,
            app.settings.nightShift,
            app.settings.proactiveEnabled,
            app.futuresSettings.scanEnabled,
            app.futuresSettings.scanIntervalMin,
            app.sports.prefs.version,
            app.chat.anyBusy,
            app.tasks.running,
        )
    wakes.forEach { flow -> scope.launch { flow.collect { wakeVersion.value += 1 } } }
    startPerfBatteryLoop(app)
    // A change a dead process left half done goes back before anybody reads it.
    scope.launch(Dispatchers.IO) { runCatching { app.areaDesk.book.sweep() }.onFailure { DiagLog.error("area-settings", "sweep failed", it) } }
    scope.launch {
        gatedLoop(wakeVersion) {
            val flags = keepAliveFlags(app)
            for (job in schedule.dueJobs(flags)) {
                DiagLog.log("KeepAlive", "dispatch=$job")
                dispatchKeepAliveJob(app, job, workers, schedule)
                schedule.markRan(job)
            }
            schedule.nextWakeMs(flags).coerceAtMost(IDLE_RECHECK_MS)
        }
    }
}

/** Owner conditions for the consolidated heartbeat, read fresh at every wake (wakes are rare, on IO). */
private suspend fun KeepAliveService.keepAliveFlags(app: ClaventApp): KeepAliveFlags {
    val futures =
        app.futuresSettings.scanEnabled.value ||
            runCatching { app.futures.executor.hasPending() }.getOrDefault(false) ||
            runCatching { app.futures.store.positions(open = true).isNotEmpty() }.getOrDefault(false) ||
            runCatching { app.futures.store.positions(Kind.REAL, true).isNotEmpty() }
                .getOrDefault(false)
    val invest =
        runCatching {
            app.invest.assets().any { !it.archived && it.cls != AssetClass.DEPOSIT }
        }.getOrDefault(false)
    val notifUnbound =
        PhoneNotificationListener.instance == null &&
            NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    val watchdog = app.settings.guardA11y.value || notifUnbound
    val widget =
        runCatching {
            AppWidgetManager.getInstance(this)
                .getAppWidgetIds(
                    ComponentName(this, ClaventWidget::class.java),
                ).isNotEmpty()
        }.getOrDefault(false)
    return KeepAliveFlags(
        futures = futures,
        priceAlerts = runCatching { priceAlerts.all().isNotEmpty() }.getOrDefault(false),
        watchdog = watchdog,
        digest = app.settings.memoryEnabled.value && app.settings.memoryDigest.value,
        writtenDigest =
            app.settings.digest.morningTimeOrNull() != null || app.settings.digest.eveningTimeOrNull() != null,
        sports = runCatching { app.sports.prefs.visibleSports().isNotEmpty() }.getOrDefault(false),
        widget = widget,
        nightShift = app.settings.nightShift.value,
        autoArchive = app.settings.autoArchive.value,
        invest = invest,
        archiveFiles =
            app.settings.archiveFilesEnabled.value && app.settings.archiveFilesSourcesSelected(),
        futuresReport = runCatching { app.futures.dailyReports.due() }.getOrDefault(false),
        mind = app.settings.proactiveEnabled.value,
        money = runCatching { app.money.active }.getOrDefault(false),
        siteApi = runCatching { AndroidSiteApi.get(app).hasRepairDue() }.getOrDefault(false),
        goals = runCatching { app.goals.active }.getOrDefault(false),
        opportunity = runCatching { app.opportunity.active }.getOrDefault(false),
        pc = runCatching { app.pc.active }.getOrDefault(false),
        exam = runCatching { app.exam.active }.getOrDefault(false),
        ownTools = runCatching { app.ownTools.night.waiting }.getOrDefault(false),
        areaSettings = runCatching { app.areaDesk.book.nextDue() != null }.getOrDefault(false),
    )
}

private suspend fun KeepAliveService.dispatchKeepAliveJob(
    app: ClaventApp,
    job: KeepAliveJob,
    workers: LoopWorkers,
    schedule: KeepAliveSchedule,
) {
    when (job) {
        KeepAliveJob.WATCHDOG -> watchdogTick(app)
        KeepAliveJob.FUTURES -> {
            app.futuresDesk.watchPendingEntries()
            val workshop = app.futuresDesk.strategyWorkshop
            if (app.futuresSettings.scanEnabled.value) {
                // First, because a scan may keep the model busy for minutes and a strategy's signal does not wait.
                runCatching { withContext(Dispatchers.IO) { app.futuresDesk.strategyRunner.tick() } }
                    .onFailure { DiagLog.error("futures-strategy", "tick failed", it) }
                if (workshop.due()) app.futuresDesk.searchStrategy()
            }
            // Both use the one background model run; waiting for it here would hold up every other job of the heartbeat.
            if (workshop.state.value !is StrategyWorkshop.State.Working) {
                runCatching { workers.scanner.tick() }
                    .onFailure { DiagLog.error("futures-scan", "tick failed", it) }
            }
            runCatching { workers.learning.tick() }
                .onFailure { DiagLog.error("futures-learning", "tick failed", it) }
        }

        // After FUTURES, so the virtual trades of the day are settled first. No model and no notice.
        KeepAliveJob.FUTURES_REPORT ->
            runCatching { app.futures.dailyReports.write() }
                .onFailure { DiagLog.error("futures-report", "daily report failed", it) }

        KeepAliveJob.PRICE_ALERTS ->
            runCatching { workers.priceWatcher.tick() }
                .onFailure { DiagLog.log("KeepAlive", "price alert tick failed") }

        KeepAliveJob.INVEST_PRICES ->
            runCatching { app.priceUpdater.tick(LocalDateTime.now()) }
                .onFailure { DiagLog.log("KeepAlive", "price tick failed") }

        KeepAliveJob.WIDGET -> ClaventWidget.refresh(this, app.currentTopSuggestion())
        KeepAliveJob.NIGHT_SHIFT ->
            runCatching { nightTick(app) }
                .onFailure { DiagLog.log("KeepAlive", "night shift failed") }

        KeepAliveJob.MIND -> app.mind.beat()

        KeepAliveJob.MONEY -> app.money.beat()

        // Its own coroutine: loading a page takes up to half a minute and must not hold up the other jobs.
        KeepAliveJob.SITE_API -> scope.launch { repairSiteRecipes(app) }
        KeepAliveJob.GOALS -> app.goals.beat()
        KeepAliveJob.OPPORTUNITY -> app.opportunity.beat()
        // Its own coroutine: a computer that is off answers only after the line gives up.
        KeepAliveJob.PC -> scope.launch { app.pc.beat() }
        KeepAliveJob.EXAM -> app.exam.beat()
        KeepAliveJob.OWN_TOOLS -> app.ownTools.night.beat()
        KeepAliveJob.AREA_SETTINGS -> app.areaDesk.book.sweep()

        KeepAliveJob.INVEST_NOTES ->
            runCatching { app.investNotes.tick(LocalDateTime.now()) }
                .onFailure { DiagLog.log("KeepAlive", "invest notes failed") }

        KeepAliveJob.DIGEST -> runCatching { app.digest.runIfDue() }
        KeepAliveJob.WRITTEN_DIGEST ->
            runCatching { app.writtenDigest.writeIfDue() }
                .onFailure { DiagLog.log("KeepAlive", "written digest failed") }
        KeepAliveJob.AUTO_ARCHIVE -> {
            val open = app.chat.runs.value.mapNotNull { it.sessionId }.toSet()
            runCatching { app.chat.history.archiveIdle(ARCHIVE_DAYS, open) }
                .onFailure { DiagLog.log("KeepAlive", "archive failed") }
        }

        KeepAliveJob.ARCHIVE_FILES -> {
            // ADR-0073: background indexing only while charging or the phone is idle; never log the text.
            val battery = getSystemService(BatteryManager::class.java)
            val power = getSystemService(PowerManager::class.java)
            val run =
                ArchiveIndexing.shouldRun(
                    enabled = app.settings.archiveFilesEnabled.value,
                    sourcesSelected = app.settings.archiveFilesSourcesSelected(),
                    charging = battery?.isCharging == true,
                    interactive = power?.isInteractive == true,
                )
            if (run) {
                runCatching {
                    withContext(Dispatchers.IO) {
                        indexArchiveFilesNow(app)
                    }
                }.onFailure { DiagLog.log("KeepAlive", "archive files indexing failed") }
            }
        }

        KeepAliveJob.SPORTS -> {
            val wait =
                runCatching { workers.sportsWatcher.tick() }
                    .onFailure { DiagLog.log("KeepAlive", "sports tick failed") }
                    .getOrDefault(SPORTS_FALLBACK_MS)
            schedule.recordSportsDelay(wait)
        }
    }
}

/** One watchdog pass: rebind accessibility (the opt-in guard) and the notification listener when dropped. */
private suspend fun KeepAliveService.watchdogTick(app: ClaventApp) {
    val component = "$packageName/${PhoneAccessibilityService::class.java.name}"
    if (app.settings.guardA11y.value && PhoneAccessibilityService.instance == null) {
        // Give Android a moment to bind on its own before forcing it (avoids fighting a user who is toggling it).
        delay(WATCHDOG_SETTLE_MS)
        if (PhoneAccessibilityService.instance == null) runCatching { ShizukuShell.ensureAccessibility(component) }
    }
    // Notification access can drop without a callback (Y10): notif_* would silently return nothing.
    // Access granted but not bound → ask for a rebind, the same way the a11y guard works.
    if (PhoneNotificationListener.instance == null &&
        NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    ) {
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(
                    this,
                    PhoneNotificationListener::class.java,
                ),
            )
        }
    }
}

/**
 * ADR-0070: while the keep-alive service runs, one battery sample at most every 15 minutes
 * (the store gates repeats). Touching [ClaventApp.perf] here, on the service's creation
 * thread, also wires the tool-latency sink before phone-mcp can serve a call.
 */
internal fun KeepAliveService.startPerfBatteryLoop(app: ClaventApp) {
    val perf = app.perf
    scope.launch {
        val idle = IdleSession(this@startPerfBatteryLoop)
        try {
            while (true) {
                runCatching { recordBatterySample(this@startPerfBatteryLoop, perf, idle::current) }
                    .onFailure { DiagLog.error("perf", "battery sample failed", it) }
                delay(PerfMath.BATTERY_INTERVAL_MS)
            }
        } finally {
            idle.close()
        }
    }
}
