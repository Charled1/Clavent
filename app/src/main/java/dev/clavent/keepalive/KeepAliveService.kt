package dev.clavent.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.apivault.DefaultApiExecutor
import dev.clavent.apivault.androidApiVault
import dev.clavent.archivefiles.archiveFileEntries
import dev.clavent.automation.ConnectorStore
import dev.clavent.automation.ConnectorTools
import dev.clavent.brain.BrainNative
import dev.clavent.budget.BudgetExport
import dev.clavent.budget.BudgetPdf
import dev.clavent.budget.CountryTool
import dev.clavent.budget.mainMoneyTools
import dev.clavent.chat.SkillDrafts
import dev.clavent.checklist.checklistTools
import dev.clavent.diag.DiagLog
import dev.clavent.engine.SubagentTemplateStore
import dev.clavent.engine.crewTools
import dev.clavent.futures.FUTURES_SCAN_TOOLS
import dev.clavent.futures.FUTURES_TOOLS
import dev.clavent.futures.Kind
import dev.clavent.futures.LearningLoop
import dev.clavent.futures.LiquidationFeed
import dev.clavent.futures.PriceAlertStore
import dev.clavent.futures.ProtectedScreen
import dev.clavent.futures.ScanPause
import dev.clavent.futures.Scanner
import dev.clavent.futures.Timeframe
import dev.clavent.futures.TopSymbolsRefresher
import dev.clavent.futures.TradingDay
import dev.clavent.futures.futuresTools
import dev.clavent.futures.loadMarketSnapshot
import dev.clavent.futures.priceAlertTools
import dev.clavent.health.LabReader
import dev.clavent.health.WatchWalk
import dev.clavent.health.foundTools
import dev.clavent.health.goalTools
import dev.clavent.health.healthDeleteTool
import dev.clavent.health.healthKeptOnPhone
import dev.clavent.health.healthTools
import dev.clavent.health.labTools
import dev.clavent.health.medTools
import dev.clavent.health.noteTools
import dev.clavent.health.trialTools
import dev.clavent.health.watchTools
import dev.clavent.health.waterTools
import dev.clavent.health.weekTools
import dev.clavent.invest.fundPricesTool
import dev.clavent.invest.investTools
import dev.clavent.invest.price.Http
import dev.clavent.invest.price.TefasReader
import dev.clavent.katki.contributionTools
import dev.clavent.mail.mailTools
import dev.clavent.mcp.Effect
import dev.clavent.mcp.McpHttpServer
import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.PhoneMcpBindGate
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolRegistry
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.providerTools
import dev.clavent.money.moneyTools
import dev.clavent.night.NightChecks
import dev.clavent.night.NightShift
import dev.clavent.notify.QuietHours
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalReceiver
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.signal.mindTools
import dev.clavent.siteapi.AndroidSiteApi
import dev.clavent.siteapi.siteApiTools
import dev.clavent.social.socialTools
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Kv
import dev.clavent.sports.SharedKv
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsSourceMappingStore
import dev.clavent.sports.SportsWatch
import dev.clavent.sports.sportsSourceTools
import dev.clavent.sports.sportsTools
import dev.clavent.sports.ui.periodClock
import dev.clavent.sports.ui.sportName
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.area.AreaCardTool
import dev.clavent.tools.area.CardShowTool
import dev.clavent.tools.automation.SkillListTool
import dev.clavent.tools.automation.SkillProposeTool
import dev.clavent.tools.automation.automationTools
import dev.clavent.tools.automation.connectorTools
import dev.clavent.tools.automation.taskEditTools
import dev.clavent.tools.calendar.CalendarTool
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.files.FileRules
import dev.clavent.tools.media.ScreenSemanticEntry
import dev.clavent.tools.memory.ArchiveSearchTool
import dev.clavent.tools.memory.SavedSearchTool
import dev.clavent.tools.memory.explicitMemoryTools
import dev.clavent.tools.memory.gapTools
import dev.clavent.tools.memory.memoryTools
import dev.clavent.tools.screen.ImageOcrTool
import dev.clavent.tools.screen.UploadPath
import dev.clavent.tools.screen.ocrImageFile
import dev.clavent.tools.system.ApprovalSnapshot
import dev.clavent.tools.system.McpSnapshot
import dev.clavent.tools.system.RemoteState
import dev.clavent.tools.system.statusTools
import dev.clavent.tools.workspace.workspaceHostRoot
import dev.clavent.tools.workspace.workspaceTools
import dev.clavent.ui.chat.DayFacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicReference

/** Promotes [service] to foreground with [notification]; false when the system refuses it (logged here). */
private fun tryStartForeground(
    service: Service,
    notification: Notification,
): Boolean =
    runCatching {
        ServiceCompat.startForeground(
            service,
            StatusDashboard.NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
    }.onFailure { DiagLog.error("keepalive", "startForeground failed", it) }
        .isSuccess

/** Foreground service (type specialUse, ADR-0005) that keeps phone-mcp alive while the screen is off. */
class KeepAliveService : Service() {
    private var server: McpHttpServer? = null

    /** Shared by the price alert tools and their watcher (one preferences file of its own). */
    internal val priceAlerts by lazy {
        val prefs = getSharedPreferences("price_alerts", MODE_PRIVATE)
        PriceAlertStore(
            object : Kv {
                override fun get(key: String): String? = prefs.getString(key, null)

                override fun put(
                    key: String,
                    value: String?,
                ) = prefs.edit().putString(key, value).apply()
            },
        )
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as ClaventApp
        // Recovery mode (a database failed to open): the DB-backed services were never wired, so touching
        // them here would crash — and START_STICKY would restart into the same crash. Stop instead.
        if (app.startupFailure.value != null) {
            stopSelf()
            return
        }
        // P0-07: `live` is set only once foreground; never-foreground must not read as running.
        startedAtMs.value = System.currentTimeMillis()
        // One store shared by connector_* tools and the ConnectorEngine below (ADR-0004): the engine
        // re-reads it on every event, so a save/delete through the tools takes effect at once.
        val connectorStore = ConnectorStore(File(filesDir, "connectors"))
        val riskOf = AtomicReference<(String) -> Risk?>({ null })
        installMediaImageGate(app)
        installMediaEnds(app)
        // ADR-0076: one vault/executor pair behind the agent's sports-source mapping tools.
        val sportsVault = androidApiVault(app, app.secrets)
        val sportsExecutor = DefaultApiExecutor(sportsVault, audit = app.audit::write)
        val sportsMappingStore =
            app.sports.mappingStore ?: SportsSourceMappingStore(
                SharedKv(app),
                app.audit::write,
            )
        val handler =
            ToolRegistry.handler(
                this,
                app.approvals,
                { app.settings.disabledGroups.value },
                automationTools(app.tasks) { app.chatTaskOrigin() } +
                    taskEditTools(app.tasks) +
                    connectorTools(connectorStore) { riskOf.get().invoke(it) } +
                    workspaceTools(
                        workspaceHostRoot(File(filesDir, "home")),
                    ) +
                    memoryTools(app.memory.store, app.digest.digests) { app.memory.recording } +
                    explicitMemoryTools(app.userMemory) { res, arg ->
                        if (arg == null) getString(res) else getString(res, arg)
                    } +
                    gapTools(app.gaps) +
                    healthKeptOnPhone(
                        dev.clavent.tools.own.ownTools(app.ownTools.store, app.ownTools.runner),
                        app.ownTools.store,
                        app.settings::modelSeesHealth,
                    ) +
                    SavedSearchTool(app::savedSearch) +
                    ArchiveSearchTool {
                        archiveFileEntries(this)
                    } +
                    SkillProposeTool(SkillDrafts(filesDir)) +
                    SkillListTool(filesDir) +
                    dev.clavent.budget.budgetTools(
                        app.budgetStore,
                        onChange = app.budgetDesk::changed,
                        rules = app.budgetStore,
                        mainLine = app.mainMoney::statusLine,
                        recurringApproval = { what, dates ->
                            getString(R.string.budget_recurring_approve_title) to
                                getString(R.string.budget_recurring_approve_detail, what, dates)
                        },
                        share = app.mainMoneyPrefs,
                        pool = app.budgetDesk.poolReader,
                        savingMoveTitle = { getString(R.string.budget_saving_move_title) },
                        drafts = app.budgetDrafts,
                        export = { ym ->
                            val ctx = this@KeepAliveService
                            val file =
                                BudgetExport.write(ctx, app.budgetDesk.poolReader, app.budgetStore::read, {
                                    runCatching { app.budgetStore.recurring() }.getOrDefault(emptyList())
                                }, ym)
                            BudgetPdf.share(ctx, file)
                            file
                        },
                    ) { getString(R.string.budget_write_failed_db) } +
                    mainMoneyTools(app.mainMoney) +
                    moneyTools(app.money.book) + CountryTool(app.country.store) + AreaCardTool() + CardShowTool() + checklistTools(app.checklists) +
                    siteApiTools(AndroidSiteApi.get(app)) +
                    investTools(
                        app.invest,
                        unverified = { app.getString(R.string.invest_price_unverified, it) },
                    ) +
                    fundPricesTool(
                        TefasReader(Http.default)::history,
                    ) +
                    healthTools(
                        app.health,
                        app.healthPrefs,
                        modelMayRead = app.settings::modelSeesHealth,
                    ) {
                        getString(R.string.health_record_approve_title)
                    } +
                    medTools(
                        app.healthBook,
                        onChange = { scope.launch { app.healthDesk.medicines.refresh() } },
                        modelMayRead = app.settings::modelSeesHealth,
                        deleteTitle = { getString(R.string.health_med_delete_title) },
                    ) +
                    noteTools(app.healthBook, modelMayRead = app.settings::modelSeesHealth) {
                        getString(R.string.health_note_delete_title)
                    } +
                    goalTools(app.health, app.healthPrefs, modelMayRead = app.settings::modelSeesHealth) +
                    waterTools(app.health, app.healthPrefs, modelMayRead = app.settings::modelSeesHealth) +
                    weekTools(app.healthDesk.week.desk, app.healthPrefs, app.settings::modelSeesHealth) {
                        scope.launch { app.healthDesk.week.refresh() }
                    } +
                    trialTools(app.healthDesk.trials.desk, app.healthPrefs) { scope.launch { app.healthDesk.trials.refresh() } } +
                    watchTools(
                        app.healthDesk.watch,
                        WatchWalk(
                            read = { ToolRegistry.readScreen() },
                            call = { n, a -> ToolRegistry.liveHandler?.call(n, a) ?: ToolResult("the phone tools are not ready", Effect.FAILED) },
                        ),
                        appName = InstalledApps(this)::label,
                    ) { getString(R.string.health_record_approve_title) } +
                    foundTools(app.healthDesk.finder, app.settings::modelSeesHealth) +
                    mindTools(app.mind.store, app.mind.settings, app.mind.words).map(app.areaDesk::booked) +
                    app.areaDesk.tools() +
                    app.goals.tools() +
                    app.opportunity.tools() +
                    app.exam.tools() +
                    socialTools(app.social.desk) +
                    contributionTools(app) +
                    crewTools(
                        SubagentTemplateStore(filesDir),
                        known = { ToolRegistry.liveHandler?.all.orEmpty().map { it.name }.toSet() },
                    ) +
                    mailTools(
                        app.mail,
                        File(Environment.getExternalStorageDirectory(), AgentFolder.PATH),
                    ) +
                    listOf(
                        healthDeleteTool(app.health, app.healthBook) {
                            getString(R.string.health_delete_title)
                        },
                    ) +
                    sportsTools(app.sports) { key ->
                        getString(
                            R.string.sports_enable_title,
                            Sport.byKey(key)?.let {
                                getString(sportName(it))
                            } ?: key,
                        )
                    }.map(app.areaDesk::booked) +
                    sportsSourceTools(
                        app.sports,
                        sportsMappingStore,
                        sportsVault,
                        sportsExecutor,
                    ) +
                    labTools(app.healthBook, modelMayRead = app.settings::modelSeesHealth, read = { path ->
                        val uploads = File(filesDir, "home/uploads")
                        val shared = uploads
                        LabReader(
                            upload = {
                                UploadPath.resolve(
                                    it,
                                    listOf(uploads, shared),
                                    mapOf("/root/uploads/" to uploads, "/root/shared/uploads/" to shared),
                                )
                            },
                            shared = {
                                val root = Environment.getExternalStorageDirectory()
                                FileRules(root).resolve(it)
                            },
                        ).read(path)
                    }) +
                    ImageOcrTool(
                        roots = {
                            listOf(File(filesDir, "home/uploads"))
                        },
                        aliases = {
                            mapOf(
                                "/root/uploads/" to File(filesDir, "home/uploads"),
                                "/root/shared/uploads/" to File(filesDir, "home/uploads"),
                            )
                        },
                        ocr = { ocrImageFile(it) },
                    ) +
                    futuresTools(app.futures) +
                    priceAlertTools(priceAlerts, { app.futures.client.markPrice(it) }) +
                    statusTools(
                        approval = {
                            ApprovalSnapshot(
                                autonomous = app.approvals.autoActive,
                                fullApproval = app.approvals.fullActive.value,
                                pending = app.approvals.pending.value.map { it.tool to it.title },
                                paused = PauseGate.shared.paused.value,
                                protectedScreen = ProtectedScreen.isOpen(),
                                disabledGroups = app.settings.disabledGroups.value,
                            )
                        },
                        mcp = {
                            McpSnapshot(
                                phonePort = server?.boundPort,
                                remote =
                                    app.remoteMcp.all().map {
                                        RemoteState(
                                            it.id,
                                            it.name,
                                            it.url,
                                            it.enabled,
                                            RemoteMcpTokens(app.secrets).of(it) != null,
                                        )
                                    },
                            )
                        },
                        usage = app.usage::lastDays,
                    ) +
                    providerTools(
                        app.dshProviders,
                        app.settings,
                        app.usage,
                    ) {},
                { app.settings.financeExempt.value },
                app.agentScreen,
                app.decisions,
                app.navPaths,
                secrets = app.secrets,
                unlocker = app::unlockForAgent,
                taskCall = app.goals.seen::phone,
                chainTouched = app.chainLedger::touched,
                ownerGate = { app.ownerGate.allow(it.name) },
                audit = app.audit::write,
                memoryItems = { app.userMemory.all().map { it.id to it.text } },
                screenMemoryEntries = {
                    // Bounded recent window for semantic screen search: last 30 days, newest 200 entries.
                    app.memory.store.days().take(30)
                        .flatMap { day -> app.memory.store.read(day) }
                        .reversed()
                        .take(200)
                        .mapIndexed { index, e ->
                            ScreenSemanticEntry(
                                id = "${e.date} ${e.time} #$index",
                                date = e.date.toString(),
                                time = e.time,
                                app = e.app,
                                title = e.title,
                                text = e.text,
                            )
                        }
                },
                onScreenChanged = app.approvals::screenChanged,
                screenImagesAllowed = app.routes::imagesAllowed,
                mediaProviders = app.dshProviders::mediaProviders,
                keyPlaces = app.keys,
            )
        // Deterministic connectors (ADR-0004, G3/U6): steps go through the same handler, so PolicyEngine gates them.
        riskOf.set(handler::riskOf)
        app.tasks.connectors =
            dev.clavent.automation.ConnectorEngine(
                connectorStore,
                ConnectorTools { tool, args ->
                    // P0-07: stamp connector activity so the background-health card can show it.
                    BackgroundRunStore(this@KeepAliveService).recordConnectorRun(System.currentTimeMillis())
                    val result = handler.call(tool, args)
                    if (result.effect == Effect.FAILED || result.effect == Effect.NEEDS_USER) {
                        throw IllegalStateException(result.text)
                    }
                    result.text
                },
                onErrorAsk = { message -> app.approvals.request("connector", getString(R.string.connector_error_title), message) },
                toolRisk = handler::riskOf,
                askUntrustedStep = handler::askUntrustedStep,
            ).also { engine ->
                engine.onCompleted = { name, result -> recordConnectorOutcome(app, name, result) }
            }
        app.tasks.start()
        // Old screen-memory notes go when the service starts (at least once per boot); off the main thread.
        kotlin.concurrent.thread(name = "memory-prune", isDaemon = true) {
            if (app.settings.memoryEnabled.value) app.memory.store.prune(app.settings.memoryKeepDays.value)
            if (app.settings.memoryEnabled.value) {
                runCatching { app.vault.pruneLegacy(app.settings.memoryKeepDays.value, LocalDate.now()) }
            }
            if (app.settings.memoryEnabled.value) app.notificationLog.prune(app.settings.memoryKeepDays.value, LocalDate.now())
        }
        // One listener per process: a repeated onCreate must not build (or bind) a second server.
        if (server == null) {
            server =
                McpHttpServer(handler, token = { TokenStore.get(this) }, logError = DiagLog::error)
        }
        // May fail (e.g. FGS restrictions): recorded in `startFailed` for the health card, but the server
        // still starts so a UI retry can reach it; onDestroy tolerates null (O6).
        recordForegroundResult(
            tryStartForeground(this, buildNotification((application as ClaventApp).approvals.fullActive.value)),
        )
        scope.launch {
            app.approvals.fullActive.collect {
                runCatching { publishStatus() }.onFailure { DiagLog.error("KeepAlive", "approval status failed", it) }
            }
        }
        // Bind off-main: BindRetry backs off while the previous process still holds the port.
        scope.launch(Dispatchers.IO) { bindPhoneMcp(server, filesDir, phoneMcpBindGate) { isActive } }
        scope.launch {
            app.futuresSettings.scanEnabled.collectLatest { enabled ->
                if (enabled) LiquidationFeed.watch(app.futures.liquidations)
            }
        }
        val topSymbols =
            TopSymbolsRefresher(
                fetch = { app.futures.client.topUsdtPerpetuals() },
                settings = app.futuresSettings,
                clock = System::currentTimeMillis,
            )
        val scanner =
            Scanner(
                market = { symbol -> loadMarketSnapshot(app.futures.client, symbol) },
                enabled = { app.futuresSettings.scanEnabled.value },
                watchlist = { app.futuresSettings.watchlist.value },
                intervalMin = { app.futuresSettings.scanIntervalMin.value },
                limit = { app.futures.paperLimit() },
                store = app.futures.store,
                run =
                    { prompt ->
                        app.tasks.scanRun(
                            prompt,
                            getString(R.string.futures_scan_title),
                            FUTURES_SCAN_TOOLS,
                        )
                    },
                clock = System::currentTimeMillis,
                contextId = { app.futures.client.contextId() },
                beforeTick = { withContext(Dispatchers.IO) { topSymbols.refreshIfStale() } },
                pause = {
                    val prefs = getSharedPreferences(QuietHours.PREFS, MODE_PRIVATE)
                    val quiet = QuietHours.active(prefs)
                    // One signed request per tick: scanning resumes by itself once the key works and is locked to an IP.
                    // A network error gives no status; the scan then runs and reports its own failure.
                    val real =
                        if (quiet) {
                            null
                        } else {
                            withContext(Dispatchers.IO) {
                                runCatching { app.futures.client.activeKeyStatus() }.getOrNull()
                            }
                        }
                    ScanPause.decide(quiet, real)
                },
                onPause = { app.futures.scanPause.value = it },
                entries = app.futures.scanEntries,
                futures = app.futures,
                onRunFailed = { app.futuresDesk.notifier.scanFailed(it) },
            )
        val learning =
            LearningLoop(
                store = app.futures.store,
                paperResetAt = { app.futuresSettings.paperResetAt.value },
                onPaperOpened = { app.futuresDesk.notifyPositionOpened(it) },
                market = { symbol -> app.futures.client.klines(symbol, Timeframe.H1, 500) },
                minutes = { symbol, from -> app.futures.client.minuteKlines(symbol, from) },
                run =
                    { prompt ->
                        app.tasks.scanRun(
                            prompt,
                            getString(R.string.futures_learning_title),
                            FUTURES_TOOLS,
                        )
                    },
                rules = { app.futures.rules() },
                agentRules = app.agentRules,
                clock = System::currentTimeMillis,
                contextId = { app.futures.client.contextId() },
                asks = { it.proposalId == null || !app.futures.executor.actsAlone(it.contextId.orEmpty()) },
                funding = { symbol, from -> app.futuresDesk.funding.load(symbol, from) },
            )
        startKeepAliveLoops(app, scanner, learning)
        scope.launch(Dispatchers.IO) {
            app.futuresSettings.accountRevision.collectLatest {
                val connected = app.futuresSettings.hasCredentials()
                DayStartReceiver.schedule(this@KeepAliveService, connected)
                if (!connected) return@collectLatest
                val schedule = DayStartSchedule(TradingDay.zone)
                while (isActive) {
                    val now = System.currentTimeMillis()
                    val wait = schedule.waitMs(now)
                    if (wait > 0L) {
                        delay(wait)
                        continue
                    }
                    val captured =
                        runCatching { app.futures.sync.captureDayStart() }
                            .onFailure { DiagLog.error("futures-day-start", "midnight snapshot failed", it) }
                            .getOrDefault(false)
                    schedule.record(now, captured)
                }
            }
        }
        // The suggestion engine and the bubble live as long as this service does (G-7/O12): tie them to it here and
        // free them in onDestroy, so their scopes never leak past the service.
        app.suggestions.start()
        app.bubble.start()
        // Gece tasarımı B: the status notification redraws once a minute, and at once when its switches change.
        scope.launch {
            while (isActive) {
                val seen = app.dashPrefs.changes.value
                runCatching { refreshStatus() }.onFailure { DiagLog.log("KeepAlive", "status refresh failed") }
                withTimeoutOrNull(60_000L) { app.dashPrefs.changes.first { v -> v != seen } }
            }
        }
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if ((application as? ClaventApp)?.startupFailure?.value != null) {
            stopSelf()
            return START_NOT_STICKY
        }
        // A retry from the background-health card reaches an already-created instance as a start command:
        // re-attempt foreground promotion when the first try was refused.
        if (startFailed.value) {
            recordForegroundResult(
                tryStartForeground(this, buildNotification((application as ClaventApp).approvals.fullActive.value)),
            )
        }
        // A later start command never opens a second listener (McpHttpServer.start guards that); it only
        // retries the bind when the port was still busy at onCreate, off the main thread. A bind that
        // stays busy is logged by the server itself and leaves the service running without phone-mcp.
        val current = server
        if (current != null && !McpHttpServer.live.value) {
            scope.launch {
                runCatching { bindPhoneMcp(current, filesDir, phoneMcpBindGate) { isActive } }
                    .onFailure { DiagLog.error("keepalive", "phone-mcp server start failed", it) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        live.value = false
        startFailed.value = false
        (application as? ClaventApp)?.let { app ->
            // In recovery mode suggestions was never wired; bubble was, but skipping both is harmless.
            if (app.startupFailure.value == null) {
                runCatching { app.suggestions.stop() }
                app.bubble.stop()
            }
        }
        scope.cancel()
        // Release the port here; a stop failure is logged, never thrown out of onDestroy.
        runCatching { server?.stop() }
            .onFailure { DiagLog.error("keepalive", "phone-mcp server stop failed", it) }
        server = null
        PhoneMcpEndpoint.clear(
            File(filesDir, PhoneMcpEndpoint.FILE_NAME),
        )
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Gece tasarımı B: the favourite's game line from the sports watcher; null when there is none today. */
    @Volatile internal var dashMatch: String? = null

    /** The facts the status notification shows now, already formatted; null on the first build. */
    @Volatile private var dashFacts: DashFacts? = null

    /** "GS 2–1 TS · 67' · Süper Lig" for a live game, "GS – TS · 20:00 · Süper Lig" for a coming one. */
    internal fun matchLine(g: Game): String {
        val league = (application as ClaventApp).sports.leagueName(g.leagueId)
        val head =
            if (g.state == GameState.LIVE) {
                listOf(
                    SportsWatch.score(g),
                    periodClock(g) { id, args -> getString(id, *args) }.ifBlank { null },
                )
            } else {
                val at = Instant.ofEpochMilli(g.start).atZone(ZoneId.systemDefault()).toLocalTime()
                listOf("${g.home.name} – ${g.away.name}", DateTimeFormatter.ofPattern("HH:mm").format(at))
            }
        return (head + league).filterNotNull().joinToString(" · ")
    }

    /** Reads the facts (blocking, on this IO scope) and redraws the one notification. */
    private suspend fun refreshStatus() {
        val app = application as ClaventApp
        dashFacts =
            readDashboard(
                app.dashPrefs.get(),
                match = dashMatch,
                pressure = { DayFacts.pressure(app) },
                spend = { DayFacts.budgetLeft(app) },
                money = { DayFacts.mainMoney(app) },
                futures = { futuresLine(app) },
            )
        publishStatus()
    }

    private var posted: DashboardPost? = null

    // Approval changes and the periodic refresh share a single writer. A failed post must be retried.
    @Synchronized
    private fun publishStatus() {
        val app = application as ClaventApp
        val state = dashboardPost(app.approvals.fullActive.value)
        if (state == posted) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(state))
        posted = state
    }

    private suspend fun futuresLine(app: ClaventApp): String? {
        val contextId = app.futures.client.contextId()
        val positions =
            app.futures.store.positions(Kind.REAL, true)
                .filter { it.contextId == contextId }
        return StatusDashboard.futures(positions.map { it.unrealizedPnl }) { n, sum ->
            if (sum == null) {
                getString(R.string.dash_futures_open, n)
            } else {
                val pnl =
                    NumberFormat.getNumberInstance().apply {
                        maximumFractionDigits = 2
                        minimumFractionDigits = 2
                    }
                getString(R.string.dash_futures_value, n, (if (sum > 0) "+" else "") + pnl.format(sum))
            }
        }
    }

    private fun lineText(l: DashLine): String =
        getString(
            when (l.kind) {
                DashKind.MATCH -> R.string.dash_line_match
                DashKind.HEALTH -> R.string.dash_line_health
                DashKind.SPEND -> R.string.dash_line_spend
                DashKind.MONEY -> R.string.dash_line_money
                DashKind.FUTURES -> R.string.dash_line_futures
            },
            l.value,
        )

    internal fun nightTick(app: ClaventApp) {
        val now = ZonedDateTime.now()
        val battery = getSystemService(BatteryManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        val run =
            NightShift.shouldRun(
                now,
                enabled = app.settings.nightShift.value,
                charging = battery?.isCharging == true,
                idle = power?.isInteractive == false,
                lastRun = app.settings.nightShiftLast,
            )
        if (!run) return
        app.settings.nightShiftLast = now.toLocalDate()
        val dayStart = now.toLocalDate().atStartOfDay(now.zone)
        val checks =
            NightChecks(
                engine = BrainNative.available,
                mcp = McpHttpServer.live.value,
                shizuku = runCatching { ShizukuShell.refresh() == ShizukuState.READY }.getOrDefault(false),
                eventTimes =
                    runCatching {
                        CalendarTool(this)
                            .startTimes(dayStart.toInstant().toEpochMilli(), dayStart.plusDays(1).toInstant().toEpochMilli())
                    }.getOrNull(),
            )
        val text: (Int, List<Any>) -> String = { id, args -> getString(id, *args.toTypedArray()) }
        val lines = NightShift.lines(checks, text)
        app.proactiveFeed.add(NightShift.card(now, lines, text))
    }

    /** Thinking, the phone's tools and Shizuku's watchdog in one line for the expanded view. */
    private fun servicesLine(): String {
        fun mark(on: Boolean) = if (on) "✓" else "—"
        val engine = BrainNative.available
        val shizuku = runCatching { ShizukuShell.refresh() == ShizukuState.READY }.getOrDefault(false)
        return getString(R.string.dash_services, mark(engine), mark(McpHttpServer.live.value), mark(shizuku))
    }

    private fun dashboardPost(full: Boolean): DashboardPost {
        val app = application as ClaventApp
        return DashboardPost(
            full,
            app.dashPrefs.get(),
            dashFacts ?: DashFacts(),
            servicesLine(),
            getString(if (full) R.string.full_approval_on_notice else R.string.keepalive_text, server?.boundPort ?: 0),
            resources.configuration.locales.toLanguageTags(),
        )
    }

    private fun buildNotification(full: Boolean) = buildNotification(dashboardPost(full))

    private fun buildNotification(state: DashboardPost) =
        run {
            val (full, prefs, facts, services, notice) = state
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_keepalive), NotificationManager.IMPORTANCE_LOW),
            )
            val open =
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                )

            fun make(masked: Boolean): NotificationCompat.Builder {
                val lines = StatusDashboard.lines(facts, prefs, masked).map(::lineText)
                // Collapsed: the facts on one line (the full-approval notice comes first while it is on).
                val collapsed = if (full || lines.isEmpty()) notice else lines.joinToString(" · ")
                val expanded = (if (full) listOf(notice) else emptyList()) + lines + services
                return NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_clavent)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(collapsed)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(expanded.joinToString("\n")))
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setSilent(true)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
            }
            val builder = make(masked = false)
            // Lock screen: the same lines, or (Kilitliyken gizle) a version with the amounts masked.
            if (StatusDashboard.needsPublic(prefs)) {
                builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(make(masked = true).build())
            } else {
                builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            }
            if (full) {
                val off =
                    PendingIntent.getBroadcast(
                        this,
                        FULL_OFF_REQUEST,
                        Intent(this, ApprovalReceiver::class.java)
                            .putExtra(ApprovalCenter.EXTRA_FULL_OFF, true),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                builder.addAction(0, getString(R.string.full_approval_turn_off), off)
            }
            builder.build()
        }

    /** One phone-mcp bind at a time: onCreate and the onStartCommand right after it must not double-bind. */
    private val phoneMcpBindGate = PhoneMcpBindGate()

    companion object {
        /** True only while an instance is foreground; the background-health card shows it. */
        val live = MutableStateFlow(false)

        /**
         * True when the last start attempt was refused (startForegroundService threw, or
         * startForeground failed): the card shows "failed to start" with a retry instead of
         * reading an existing instance as running (2.0 report item 25).
         */
        val startFailed = MutableStateFlow(false)

        /** When the current instance started (epoch ms); the card shows it next to [live]. */
        val startedAtMs = MutableStateFlow(0L)

        /** Records one foreground attempt: success marks the service live, failure marks it failed. */
        internal fun recordForegroundResult(ok: Boolean) {
            startFailed.value = !ok
            if (ok) live.value = true
        }

        private const val CHANNEL_ID = "keepalive"
        private const val NOTIFICATION_ID = StatusDashboard.NOTIFICATION_ID
        private const val FULL_OFF_REQUEST = 7001

        /**
         * Asks the system to start the service. False when the start itself was refused
         * (ForegroundServiceStartNotAllowedException, a subclass of IllegalStateException, or a
         * SecurityException): recorded in [startFailed] for the health card, never thrown, so a
         * background start restriction cannot crash the caller.
         */
        fun start(context: Context): Boolean =
            try {
                context.startForegroundService(Intent(context, KeepAliveService::class.java))
                true
            } catch (e: IllegalStateException) {
                recordStartFailure(e)
            } catch (e: SecurityException) {
                recordStartFailure(e)
            }

        private fun recordStartFailure(e: Exception): Boolean {
            startFailed.value = true
            DiagLog.error("keepalive", "startForegroundService failed", e)
            return false
        }
    }
}

/**
 * F2 (ADR-0065): bind first, then record the actually-bound port in the app-private port file for the
 * engine; on failure clear any stale record so the engine is handed neither URL nor token
 * (EngineLaunch fails closed). Runs off-main (the callers' IO scopes).
 *
 * [gate] serialises binds: onCreate launches one bind async and the onStartCommand right after it used
 * to launch a second while the first was still running, and the two port-file writers raced (the first
 * writer's file was deleted under it, leaving no port file). A duplicate request is dropped — the
 * in-flight bind is the same work — and a later start command may retry once the gate is free.
 * [isActive] is the caller's scope activity: a bind that outlives its service instance (scope cancelled
 * in onDestroy while the blocking bind runs on) must not write or clear the port file afterwards.
 * onDestroy's own clear needs no such guard against a newer instance: service callbacks are main-thread
 * ordered, so a newer instance's onCreate (and this bind) can only run after that onDestroy returned.
 */
internal fun bindPhoneMcp(
    server: McpHttpServer?,
    filesDir: File,
    gate: PhoneMcpBindGate,
    isActive: () -> Boolean,
) {
    if (!isActive()) return
    val portFile = File(filesDir, PhoneMcpEndpoint.FILE_NAME)
    val ran =
        gate.tryRun {
            if (!isActive()) return@tryRun
            val bound = if (server?.start() == true) server?.boundPort else null
            if (bound != null) {
                if (isActive()) {
                    PhoneMcpEndpoint.writePort(portFile, bound) { e ->
                        DiagLog.error("keepalive", "phone-mcp port write failed", e)
                    }
                    DiagLog.log(
                        "keepalive",
                        "phone-mcp bound on $bound; port recorded=${portFile.exists()}",
                    )
                }
            } else if (isActive()) {
                PhoneMcpEndpoint.clear(portFile)
                DiagLog.error(
                    "keepalive",
                    "phone-mcp did not bind; engine will start without phone tools",
                )
            }
        }
    if (!ran) {
        DiagLog.log("keepalive", "phone-mcp bind already in progress; duplicate bind skipped")
    }
}
