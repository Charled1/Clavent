package dev.clavent.keepalive

import dev.clavent.ClaventApp
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val ARCHIVE_DAYS = 30
private const val IDLE_RECHECK_MS = 5 * 60_000L
private const val SPORTS_FALLBACK_MS = 10 * 60_000L
private const val WATCHDOG_SETTLE_MS = 3_000L

/** The workers the consolidated heartbeat drives, built once in [KeepAliveService.startKeepAliveLoops]. */
private class LoopWorkers(
    val scanner: dev.clavent.futures.Scanner,
    val learning: dev.clavent.futures.LearningLoop,
    val priceWatcher: dev.clavent.futures.PriceAlertWatcher,
    val sportsWatcher: dev.clavent.sports.SportsWatcher,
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
    scanner: dev.clavent.futures.Scanner,
    learning: dev.clavent.futures.LearningLoop,
) {
    val schedule = KeepAliveSchedule()
    val wakeVersion = MutableStateFlow(0)
    // Price alerts (PriceAlerts.kt): model-free, the public mark price once a minute while any alert waits.
    val priceNotifier = dev.clavent.futures.FuturesNotifier(this@startKeepAliveLoops)
    val priceWatcher =
        dev.clavent.futures.PriceAlertWatcher(priceAlerts, { s ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.futures.client.markPrice(s) }
        }) { a, p ->
            priceNotifier.priceAlert(a, p)
        }
    // Sports watcher (ADR-0046): alerts, the favourite team's cards and the lock-screen live score.
    val sportsWatcher =
        dev.clavent.sports.SportsWatcher(
            app.sports,
            dev.clavent.sports.SharedKv(this@startKeepAliveLoops),
            dev.clavent.sports.SportsNotifier(this@startKeepAliveLoops, app.proactiveFeed),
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
            app.settings.writtenDigestEnabled,
            app.settings.writtenDigestMorningOn,
            app.settings.writtenDigestEveningOn,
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
    scope.launch {
        gatedLoop(wakeVersion) {
            val flags = keepAliveFlags(app)
            for (job in schedule.dueJobs(flags)) {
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
            runCatching { app.futures.store.positions(dev.clavent.futures.Kind.REAL, true).isNotEmpty() }
                .getOrDefault(false)
    val invest =
        runCatching {
            app.invest.assets().any { !it.archived && it.cls != dev.clavent.invest.AssetClass.DEPOSIT }
        }.getOrDefault(false)
    val notifUnbound =
        dev.clavent.tools.notify.PhoneNotificationListener.instance == null &&
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    val watchdog = app.settings.guardA11y.value || notifUnbound
    val widget =
        runCatching {
            android.appwidget.AppWidgetManager.getInstance(this)
                .getAppWidgetIds(
                    android.content.ComponentName(this, dev.clavent.quick.ClaventWidget::class.java),
                ).isNotEmpty()
        }.getOrDefault(false)
    return KeepAliveFlags(
        futures = futures,
        priceAlerts = runCatching { priceAlerts.all().isNotEmpty() }.getOrDefault(false),
        watchdog = watchdog,
        digest = app.settings.memoryEnabled.value && app.settings.memoryDigest.value,
        writtenDigest =
            app.settings.digestMorningTimeOrNull() != null || app.settings.digestEveningTimeOrNull() != null,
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
        siteApi = runCatching { dev.clavent.siteapi.AndroidSiteApi.get(app).hasRepairDue() }.getOrDefault(false),
        goals = runCatching { app.goals.active }.getOrDefault(false),
        opportunity = runCatching { app.opportunity.active }.getOrDefault(false),
        exam = runCatching { app.exam.active }.getOrDefault(false),
        ownTools = runCatching { app.ownTools.night.waiting }.getOrDefault(false),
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
            app.watchPendingEntries()
            val workshop = app.strategyWorkshop
            if (app.futuresSettings.scanEnabled.value) {
                // First, because a scan may keep the model busy for minutes and a strategy's signal does not wait.
                runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.strategyRunner.tick() } }
                    .onFailure { dev.clavent.diag.DiagLog.error("futures-strategy", "tick failed", it) }
                if (workshop.due()) app.searchStrategy()
            }
            // Both use the one background model run; waiting for it here would hold up every other job of the heartbeat.
            if (workshop.state.value !is dev.clavent.futures.StrategyWorkshop.State.Working) {
                runCatching { workers.scanner.tick() }
                    .onFailure { dev.clavent.diag.DiagLog.error("futures-scan", "tick failed", it) }
            }
            runCatching { workers.learning.tick() }
                .onFailure { dev.clavent.diag.DiagLog.error("futures-learning", "tick failed", it) }
        }

        // After FUTURES, so the virtual trades of the day are settled first. No model and no notice.
        KeepAliveJob.FUTURES_REPORT ->
            runCatching { app.futures.dailyReports.write() }
                .onFailure { dev.clavent.diag.DiagLog.error("futures-report", "daily report failed", it) }

        KeepAliveJob.PRICE_ALERTS ->
            runCatching { workers.priceWatcher.tick() }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "price alert tick failed") }

        KeepAliveJob.INVEST_PRICES ->
            runCatching { app.priceUpdater.tick(java.time.LocalDateTime.now()) }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "price tick failed") }

        KeepAliveJob.WIDGET -> dev.clavent.quick.ClaventWidget.refresh(this, app.currentTopSuggestion())
        KeepAliveJob.NIGHT_SHIFT ->
            runCatching { nightTick(app) }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "night shift failed") }

        KeepAliveJob.MIND -> app.mind.beat()

        KeepAliveJob.MONEY -> app.money.beat()

        // Its own coroutine: loading a page takes up to half a minute and must not hold up the other jobs.
        KeepAliveJob.SITE_API -> scope.launch { dev.clavent.siteapi.repairSiteRecipes(app) }
        KeepAliveJob.GOALS -> app.goals.beat()
        KeepAliveJob.OPPORTUNITY -> app.opportunity.beat()
        KeepAliveJob.EXAM -> app.exam.beat()
        KeepAliveJob.OWN_TOOLS -> app.ownTools.night.beat()

        KeepAliveJob.INVEST_NOTES ->
            runCatching { app.investNotes.tick(java.time.LocalDateTime.now()) }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "invest notes failed") }

        KeepAliveJob.DIGEST -> runCatching { app.digest.runIfDue() }
        KeepAliveJob.WRITTEN_DIGEST ->
            runCatching { app.maybeWrittenDigest() }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "written digest failed") }
        KeepAliveJob.AUTO_ARCHIVE -> {
            val open = app.chat.runs.value.mapNotNull { it.sessionId }.toSet()
            runCatching { app.chat.history.archiveIdle(ARCHIVE_DAYS, open) }
                .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "archive failed") }
        }

        KeepAliveJob.ARCHIVE_FILES -> {
            // ADR-0073: background indexing only while charging or the phone is idle; never log the text.
            val battery = getSystemService(android.os.BatteryManager::class.java)
            val power = getSystemService(android.os.PowerManager::class.java)
            val run =
                dev.clavent.memory.ArchiveIndexing.shouldRun(
                    enabled = app.settings.archiveFilesEnabled.value,
                    sourcesSelected = app.settings.archiveFilesSourcesSelected(),
                    charging = battery?.isCharging == true,
                    interactive = power?.isInteractive == true,
                )
            if (run) {
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        dev.clavent.archivefiles.indexArchiveFilesNow(app)
                    }
                }.onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "archive files indexing failed") }
            }
        }

        KeepAliveJob.SPORTS -> {
            val wait =
                runCatching { workers.sportsWatcher.tick() }
                    .onFailure { dev.clavent.diag.DiagLog.log("KeepAlive", "sports tick failed") }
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
    if (dev.clavent.tools.notify.PhoneNotificationListener.instance == null &&
        androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    ) {
        runCatching {
            android.service.notification.NotificationListenerService.requestRebind(
                android.content.ComponentName(
                    this,
                    dev.clavent.tools.notify.PhoneNotificationListener::class.java,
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
                runCatching { dev.clavent.perf.recordBatterySample(this@startPerfBatteryLoop, perf, idle::current) }
                    .onFailure { dev.clavent.diag.DiagLog.error("perf", "battery sample failed", it) }
                delay(dev.clavent.perf.PerfMath.BATTERY_INTERVAL_MS)
            }
        } finally {
            idle.close()
        }
    }
}
