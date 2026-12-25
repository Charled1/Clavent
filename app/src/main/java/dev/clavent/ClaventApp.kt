package dev.clavent

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import dev.clavent.automation.TaskRunner
import dev.clavent.automation.TaskStore
import dev.clavent.chat.Attachments
import dev.clavent.chat.ChatSession
import dev.clavent.diag.DiagLog
import dev.clavent.engine.learnThinkLevels
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalHost
import dev.clavent.policy.ApprovalHosts
import dev.clavent.quick.Bubble
import dev.clavent.settings.AppSettings
import dev.clavent.settings.SecretStore
import dev.clavent.ui.theme.Looks
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.tools.files.AgentFolder
import dev.clavent.tools.screen.AgentScreen
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.YearMonth

open class ClaventApp : Application() {
    lateinit var approvals: ApprovalCenter
        private set

    /** The agent's ask_user_question cards in the chat. */
    val questions = dev.clavent.chat.QuestionCenter()
    lateinit var chat: ChatSession

    /** The embedded dsh engine (`:engine` process) chats run on when the engine setting is dsh. */
    lateinit var dshEngine: dev.clavent.engine.EngineConnection

    /** On-device audit log of engine approval decisions. */
    lateinit var audit: dev.clavent.policy.AuditLog
        private set

    /** The chat engine's approval decider; its audit failure count shows in Diagnostics. */
    lateinit var dshApprovals: dev.clavent.policy.DshApprovals
        private set

    /** Failed audit writes of the chat decider (0 until startup wires it). */
    val auditFailureCount: Int get() = if (::dshApprovals.isInitialized) dshApprovals.auditFailureCount else 0
    lateinit var attachments: Attachments
        private set
    lateinit var bubble: Bubble
        private set
    lateinit var settings: AppSettings
    lateinit var secrets: SecretStore
        private set

    /** Opens the lock screen with the saved PIN for a live chat turn or task (ADR-0042). */
    lateinit var unlocker: dev.clavent.unlock.ScreenUnlocker
        private set

    /** ADR-0053: armed when the assistant sheet opens on the lock screen; personal calls then wait for the owner. */
    val ownerGate by lazy {
        dev.clavent.assistant.OwnerGate(
            locked = { getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true },
            prompt = {
                startActivity(
                    Intent(this, dev.clavent.assistant.AssistSheetActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(dev.clavent.assistant.AssistSheetActivity.EXTRA_OWNER, true),
                )
            },
        )
    }

    lateinit var dshProviders: dev.clavent.settings.DshProviders
        private set

    /** The last dsh turn or connection test per route, for the Settings status (OpenCode audit P0.5). */
    val modelOutcomes = dev.clavent.engine.ModelOutcomes()

    /** The decision model (ADR-0037): screen filter, screen state, described taps, chat-only turns. */
    lateinit var decisions: dev.clavent.decision.DecisionHub
        private set

    /** Saved routes (İş 4b, ADR-0038). The store opens lazily: memoryDb is created later in onCreate. */
    lateinit var navPaths: dev.clavent.navpaths.NavPaths
        private set

    lateinit var traces: dev.clavent.trace.TraceRecorder
        private set
    lateinit var voice: dev.clavent.voice.VoiceController
        private set

    /** ADR-0055: how many of Clavent's own voice screens (sheet, voice mode) are on screen; the wake word pauses then. */
    val voiceSurfaces = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** ADR-0052: the downloadable Piper reading voice. */
    private val localVoice = lazy { dev.clavent.voice.PiperVoice(filesDir, scope) { settings.readVoice.value } }
    val piperVoice by localVoice
    lateinit var tasks: TaskRunner
        private set

    /** Tasarım 5 · Ayarlar "Duraklat": tasks, triggers and proactive cards wait until Sürdür; the chat keeps working. */
    val hold by lazy {
        val p = getSharedPreferences("settings", MODE_PRIVATE)
        dev.clavent.automation.BackgroundHold(
            load = { p.getLong("holdSince", 0L).takeIf { it > 0L } },
            save = { v -> p.edit().putLong("holdSince", v ?: 0L).apply() },
        )
    }

    /** Tasarım 5 · projects: names plus a shared folder under the engine's home. */
    val projects by lazy { dev.clavent.chat.ProjectStore(java.io.File(filesDir, "projects.json"), java.io.File(filesDir, "home")) }

    lateinit var screenWorkActive: StateFlow<Boolean>
        private set

    lateinit var agentScreen: AgentScreen
        private set
    lateinit var memory: dev.clavent.memory.ScreenMemory
        private set
    lateinit var digest: dev.clavent.memory.DailyDigest
        private set

    /** A task the automation screen opens in its editor once (the morning briefing card). */
    val automationDraft = dev.clavent.automation.AutomationDraft()
    val checklistDraft = dev.clavent.checklist.ChecklistDraft()

    /** D.15: the list a Memory search hit opens on the lists screen. */
    val listOpen = dev.clavent.memory.PendingOpen()
    val memoryItemOpen = dev.clavent.memory.PendingOpen()

    /** The gap a chat notice points at (ADR-0108). */
    val gapOpen = dev.clavent.memory.PendingOpen()
    val chatDraft = dev.clavent.chat.ChatDraft()

    lateinit var checklists: dev.clavent.checklist.ChecklistStore
        private set

    /**
     * E7 "Repair engine": stops the chat engine and drops the install mark (under the installer lock); the next client()
     * unpacks the engine afresh. The caller keeps it away from a running task (same files).
     */
    suspend fun repairEngine() =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            dshEngine.stop()
            dshEngine.crashGuard.reset()
            dev.clavent.engine.EngineInstaller(
                { assets.open(it) },
                filesDir,
                dev.clavent.engine.EngineFiles.ESSENTIALS,
            ).invalidate()
            DiagLog.log("engine", "repair: install invalidated")
        }

    /** E2: the chat an agent's task_create / task_run binds to right now ([dev.clavent.automation.Origin]). */
    fun chatTaskOrigin(): String? =
        dev.clavent.automation.Origin.of(chat.busy.value, chat.currentSession(), tasks.running.value != null)

    /**
     * D.15 "Search saved": memory, lists, screen memory and daily summaries. Blocking (encrypted stores and Room); call
     * off the main thread. An unreadable list store is skipped, never fatal.
     */
    fun savedSearch(
        query: String,
        limit: Int,
    ): List<dev.clavent.memory.SavedHit> =
        dev.clavent.memory.SavedSearch.search(
            query,
            memories = userMemory.all(),
            lists = runCatching { checklists.all() }.getOrDefault(emptyList()),
            screens = { q, n -> memory.store.search(q, limit = n) },
            summaries = { q, n -> digest.digests.search(q, limit = n) },
            limit = limit,
        )

    lateinit var checklistDrafts: dev.clavent.checklist.ChecklistDrafts
        private set

    /** Explicit facts/preferences in Keystore-backed storage, separate from screen-history notes. */
    lateinit var userMemory: dev.clavent.memory.UserMemoryStore
        private set

    /** What the agent learned from its failures; the engine writes the book (ADR-0083). */
    val lessons by lazy { dev.clavent.memory.LessonStore(java.io.File(filesDir, "dsh-home/android")) }

    /** Which thinking levels each model has, as the engine last said. */
    val thinkLevels by lazy { dev.clavent.engine.ThinkLevelBook(getSharedPreferences("think_levels", MODE_PRIVATE)) }

    /** What the agent could not do, kept by the engine (ADR-0108). */
    val gaps by lazy { dev.clavent.memory.GapStore(java.io.File(filesDir, "dsh-home/android")) }

    /** The tools the agent wrote for itself, their runner and the user's decisions (ADR-0109). */
    val ownTools by lazy { dev.clavent.owntool.OwnTools(this) }

    /** How the agent's work really went; the engines write the record (ADR-0084). */
    val agentPerformance by lazy { dev.clavent.mcp.AgentPerformanceStore(java.io.File(filesDir, "dsh-home/android")) }
    lateinit var remoteMcp: dev.clavent.mcp.RemoteMcpStore
        private set

    /** The MCP and skills page (İş 5). */
    lateinit var mcpSkills: dev.clavent.mcp.McpSkills
        private set
    lateinit var suggestions: dev.clavent.assistant.SuggestionEngine
        private set

    /** İş 6: the Proactive feed (screen and settings read it) and the engine that fills it. */
    lateinit var proactiveFeed: dev.clavent.proactive.ProactiveFeed
        private set

    /** ADR-0100: Proaktif's second mind. */
    lateinit var mind: dev.clavent.mind.MindHost
        private set
    lateinit var proactive: dev.clavent.proactive.ProactiveEngine
        private set

    /** The Proactive gate; also judges bill-looking notifications from non-bank sources (spec §5.5). */
    private val proactiveGate by lazy {
        // E6: a disabled decision model costs nothing; past today's cap the gate answers from on-device rules.
        val ask =
            dev.clavent.proactive.ProactiveBudget.guard({
                settings.decision.value.enabled && settings.takeProactiveRequest()
            }, decisions::proactive)
        dev.clavent.proactive.ProactiveGate(ask = ask, label = { pkg -> pkg?.let { installedApps.label(it) } })
    }
    lateinit var notificationLog: dev.clavent.memory.NotificationHistory
        private set

    /** Screen memory, notification history and summaries (ADR-0035). */
    val memoryDb: dev.clavent.memory.db.MemoryDatabase
        get() = memoryDbDeferred.get()

    /** Per-turn usage meter (M-8, PLAN §12): shown in Settings, kept two weeks, never leaves the phone. */
    lateinit var usage: dev.clavent.usage.UsageStore
        private set

    /** ADR-0018's monthly notes in the vault: read once to move them into [budgetStore], never written again. */
    lateinit var budget: dev.clavent.budget.BudgetFile
        private set

    /** The budget database (ADR-0034): the screen watches [budgetStore]; the five budget tools write through [budgetTools]. */
    val budgetDb: dev.clavent.budget.db.BudgetDatabase
        get() = budgetDbDeferred.get()
    lateinit var budgetStore: dev.clavent.budget.db.RoomBudgetStore
        private set

    /** Health readings (ADR-0045): their own health.db, values encrypted with a Keystore key of their own. */
    val healthDb: dev.clavent.health.db.HealthDatabase
        get() = healthDbDeferred.get()
    lateinit var health: dev.clavent.health.HealthRepo
        private set
    lateinit var healthPrefs: dev.clavent.health.HealthPrefs
        private set

    /** The rows of dangerous readings (ADR-0113). */
    lateinit var healthDanger: dev.clavent.health.DangerStore
        private set

    /** Medicines, doses, entries and labs (ADR-0045 slices 2-5), same health.db. */
    lateinit var healthBook: dev.clavent.health.HealthBook
        private set
    lateinit var medNotifier: dev.clavent.health.MedNotifier
        private set

    /** The weekly look at what goes together (ADR-0113 slice 6). */
    lateinit var healthFinder: dev.clavent.health.HealthFinder
        private set

    /** The measuring week's reminders (ADR-0113). */
    lateinit var weekNotifier: dev.clavent.health.WeekNotifier
        private set

    /** The small trials and their reminders (ADR-0113 slice 7). */
    lateinit var trialNotifier: dev.clavent.health.TrialNotifier
        private set

    /** The way through the watch's own app (ADR-0113 slice 5). */
    lateinit var watchDesk: dev.clavent.health.WatchDesk
        private set

    /** A trial's notification asks the Health screen for its page. */
    val healthTrialOpen = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Which test names the user said are one (ADR-0113). */
    val labAnswers by lazy { dev.clavent.health.LabAnswerStore(this, dev.clavent.health.KeystoreFieldCipher()) }

    /** A reminder asks the Health screen for this measurement's page. */
    val healthOpen = kotlinx.coroutines.flow.MutableStateFlow<dev.clavent.health.HealthMetric?>(null)

    /** ADR-0099: the water questions and the home screen part. */
    lateinit var waterNotifier: dev.clavent.health.WaterNotifier
        private set

    /** The sports area (ADR-0046): settings, sources, the cached board. */
    lateinit var sports: dev.clavent.sports.SportsHub
        private set

    /** The portfolio (spec 2026-11-26 investment core), in the same budget.db. */
    lateinit var invest: dev.clavent.invest.InvestRepo
        private set

    /** The main balance and saving goals (user decisions 2026-12-06): anchor and the hide switch in prefs, goals in budget.db. */
    lateinit var mainMoneyPrefs: dev.clavent.budget.db.MainMoneyPrefs
        private set

    /** Gece tasarımı B: which lines the status notification shows (Settings › Notifications). */
    val dashPrefs by lazy { dev.clavent.keepalive.DashPrefsStore(this) }

    lateinit var mainMoney: dev.clavent.budget.MainMoneyService
        private set

    val priceUpdater by lazy {
        val http = dev.clavent.invest.price.Http.default
        dev.clavent.invest.price.PriceUpdater(
            invest,
            listOf(
                dev.clavent.invest.price.YahooReader(http),
                dev.clavent.invest.price.BinanceReader(http),
                dev.clavent.invest.price.TefasReader(http),
            ),
        )
    }
    val investNotes by lazy { dev.clavent.invest.investNotes(this) }
    lateinit var budgetTools: dev.clavent.budget.BudgetStore

    /** G: category limit warnings, checked after every budget write. */
    private lateinit var budgetNotifier: dev.clavent.budget.BudgetNotifier
        private set

    /** Goals over weeks (ADR-0106). */
    val goals: dev.clavent.goals.GoalHost by lazy { dev.clavent.goals.GoalHost(this) }

    /** The opportunity corner (ADR-0112). */
    val opportunity: dev.clavent.opportunity.OppHost by lazy { dev.clavent.opportunity.OppHost(this) }

    /** The mailboxes the agent may read (ADR-0116). */
    val mail: dev.clavent.mail.Mailboxes by lazy { dev.clavent.mail.Mailboxes(secrets) }

    /** The agent's exam (ADR-0115). */
    val exam: dev.clavent.exam.ExamHost by lazy { dev.clavent.exam.ExamHost(this) }

    /** The pay cycle, the fund and the bank inbox (ADR-0101). */
    val money: dev.clavent.budget.MoneyHost by lazy { dev.clavent.budget.MoneyHost(this) { title, text, id -> budgetNotifier.post(title, text, id) } }

    /** Futures core, settings and tools (ADR-0024/0025). */
    lateinit var futuresNotifier: dev.clavent.futures.FuturesNotifier
        private set
    lateinit var futures: dev.clavent.futures.Futures
        private set
    val futuresSettings: dev.clavent.futures.FuturesSettings by lazy { createFuturesSettings() }

    /** ADR-0079: the one way the agent, the learning loop and an undo change a futures rule. */
    val agentRules: dev.clavent.futures.AgentRules by lazy {
        dev.clavent.futures.AgentRules(
            futuresSettings,
            futuresStore,
            System::currentTimeMillis,
            onChanged = { change ->
                runCatching { futuresNotifier.ruleChanged(change) }
                    .onFailure { DiagLog.error("futures-notify", "rule change notice failed", it) }
            },
            onUndone = { change -> futuresNotifier.clearRuleChange(change) },
        )
    }

    /**
     * ADR-0080: candles for the agent's strategies. Always from the real market, which needs no key: a strategy is judged on
     * the prices people trade at, whichever account is active.
     */
    private val liveFuturesMarket by lazy {
        dev.clavent.futures.BinanceFutures(
            dev.clavent.futures.UrlConnectionHttp(),
            { "https://fapi.binance.com" },
            { null },
        )
    }

    /** ADR-0103: the funding virtual trades and strategies are charged is what the exchange really took. */
    val futuresFunding by lazy {
        dev.clavent.futures.FundingHistory(liveFuturesMarket::fundingRates, System::currentTimeMillis)
    }

    private val strategyHistory: dev.clavent.futures.CandleHistory by lazy {
        dev.clavent.futures.CandleHistory(liveFuturesMarket::klines, System::currentTimeMillis, futuresFunding)
    }

    val strategyLab: dev.clavent.futures.StrategyLab by lazy {
        dev.clavent.futures.StrategyLab(
            futuresStore,
            strategyHistory,
            { futuresSettings.rules.value.feeRoundTrip },
            System::currentTimeMillis,
            onStep = { strategy, step ->
                runCatching { futuresNotifier.strategyStep(strategy, step) }
                    .onFailure { DiagLog.error("futures-notify", "strategy notice failed", it) }
            },
        )
    }

    val strategyRunner: dev.clavent.futures.StrategyRunner by lazy {
        dev.clavent.futures.StrategyRunner(
            futuresStore,
            strategyLab,
            strategyHistory,
            { futuresSettings.rules.value.feeRoundTrip },
            System::currentTimeMillis,
            // A strategy is followed day and night, but nobody answers a proposal in quiet hours.
            onSignal = { strategy, trade -> if (!scanPaused()) dev.clavent.futures.proposeSignal(futures, strategy, trade) },
        )
    }

    private fun scanPaused(): Boolean =
        futures.scanPause.value != null ||
            dev.clavent.notify.QuietHours.active(getSharedPreferences(dev.clavent.notify.QuietHours.PREFS, MODE_PRIVATE))

    val strategyWorkshop: dev.clavent.futures.StrategyWorkshop by lazy {
        dev.clavent.futures.StrategyWorkshop(
            store = futuresStore,
            lab = strategyLab,
            enabled = { futuresSettings.scanEnabled.value && !scanPaused() },
            lastRun = { futuresSettings.strategyWorkshopAt },
            setLastRun = { futuresSettings.strategyWorkshopAt = it },
            clock = System::currentTimeMillis,
            run = { prompt ->
                tasks.scanRun(prompt, getString(R.string.strategy_workshop_title), dev.clavent.futures.StrategyWorkshop.TOOLS)
            },
        )
    }

    /** Looks for a new strategy, asked for on the page or due today; it goes on when the page is left. */
    fun searchStrategy() {
        scope.launch { strategyWorkshop.search() }
    }

    /** Whether Binance still accepts the active futures key; the Futures screen shows its alert as a banner. */
    lateinit var futuresKeyHealth: dev.clavent.futures.KeyHealth
        private set

    /** The old Obsidian notes: moved once, then kept in step with retention and deletes (ADR-0035). */
    val vault: dev.clavent.memory.VaultMigration by lazy { vaultMigration(processStartedAt) }
    private val processStartedAt = java.time.Instant.now()

    private fun vaultMigration(startedAt: java.time.Instant): dev.clavent.memory.VaultMigration {
        val screenDir = java.io.File(settings.memoryDir.value)
        val notesDir = dev.clavent.memory.NotificationLog.dirFor(settings.memoryDir.value)
        val digestDir = java.io.File(screenDir, dev.clavent.memory.DailyDigest.FOLDER)
        return dev.clavent.memory.VaultMigration(
            legacyScreen = dev.clavent.memory.VaultStore({ screenDir }),
            legacyNotifications = dev.clavent.memory.NotificationLog({ notesDir }),
            legacyDigests = dev.clavent.memory.FileDigestStore { digestDir },
            legacyDirs = listOf(screenDir, notesDir),
            screen = memory.store,
            notifications = notificationLog,
            digests = digest.digests,
            markerFile = java.io.File(java.io.File(filesDir, "memory"), "migrated-from-vault"),
            startedAt = { startedAt },
        )
    }

    fun budgetDir(): java.io.File = java.io.File(java.io.File(settings.memoryDir.value).parentFile, "Bütçe")

    /** H2: Ask clears every override; Autonomous enables only AutoPolicy-covered tools. */
    fun setWorkMode(mode: dev.clavent.policy.WorkMode) {
        settings.setWorkMode(mode)
        if (!dev.clavent.policy.WorkModePolicy.enter(mode, approvals.fullActive.value)) approvals.setFull(false)
    }

    private lateinit var bankBills: dev.clavent.assistant.BankBills
    internal lateinit var installedApps: dev.clavent.tools.apps.InstalledApps

    /** When this process started: notifications posted earlier are the listener's catch-up, already in the vault. */
    private val startedAt = System.currentTimeMillis()

    /** Activities of ours currently resumed; replies are notified only when none is. */
    @Volatile private var resumed = 0

    @Volatile private var liveTalk = false

    /** A live talk opens or ends: it speaks and listens over other apps, and its strip stands in for the bubble. */
    fun setLiveTalk(on: Boolean) {
        if (liveTalk == on) return
        liveTalk = on
        voiceSurfaces.value = (voiceSurfaces.value + if (on) 1 else -1).coerceAtLeast(0)
        bubble.setLiveTalk(on)
        voice.setForeground(on || resumed > 0)
    }

    /** One of our screens is in front. */
    val showing: Boolean get() = resumed > 0

    /** Process-lifetime scope. Public for work that must outlive the screen that started it (G1/D5). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val pendingEntryLock by lazy { futuresLock("limit-entry") }
    private val pendingEntryWatch by lazy {
        futuresWatch(
            pendingEntryLock, dev.clavent.futures.PendingEntryReceiver.Alarm.ENTRIES, 3_000L,
            { futures.executor.hasPending() }, { futures.executor.checkPending() },
        )
    }
    private val positionLock by lazy { futuresLock("position-plan") }
    private val positionWatch by lazy {
        futuresWatch(
            positionLock, dev.clavent.futures.PendingEntryReceiver.Alarm.POSITIONS, 60_000L,
            { futures.executor.hasManaged() }, { futures.executor.managePositions() },
        )
    }

    private fun futuresLock(name: String) =
        getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "clavent:$name").apply { setReferenceCounted(false) }

    private fun futuresWatch(
        lock: android.os.PowerManager.WakeLock,
        alarm: dev.clavent.futures.PendingEntryReceiver.Alarm,
        pauseMs: Long,
        waiting: suspend () -> Boolean,
        check: suspend () -> Unit,
    ) = dev.clavent.futures.PendingEntryWatch(
        waiting = waiting,
        check = check,
        armBackup = { dev.clavent.futures.PendingEntryReceiver.schedule(this, alarm) },
        cancelBackup = { dev.clavent.futures.PendingEntryReceiver.cancel(this, alarm) },
        hold = { lock.acquire(FUTURES_CHECK_MS) },
        release = { if (lock.isHeld) lock.release() },
        pauseMs = pauseMs,
    )

    internal fun notifyPositionOpened(position: dev.clavent.futures.Position, demo: Boolean = false) {
        val title = when {
            position.kind == dev.clavent.futures.Kind.PAPER -> R.string.futures_paper_opened
            demo -> R.string.futures_demo_opened
            else -> R.string.futures_real_opened
        }
        val message = getString(title, position.symbol, position.side.name)
        if (::bubble.isInitialized) bubble.positionOpened(message)
        runCatching { futuresNotifier.opened(position, message) }
            .onFailure { DiagLog.error("futures-notify", "position notification failed", it) }
    }

    /** Watches waiting limit entries and the open positions that follow a plan, while there are any. */
    fun watchPendingEntries() {
        if (!::futures.isInitialized) return
        for (watch in listOf(pendingEntryWatch, positionWatch)) {
            scope.launch(Dispatchers.IO) {
                runCatching { watch.run() }.onFailure { DiagLog.error("futures-pending", "watch ended", it) }
            }
        }
    }

    /** The phone may sleep again as soon as the alarm's receiver returns, so it is kept awake until the watches look. */
    internal fun wakeFuturesWatches() {
        for (lock in listOf(pendingEntryLock, positionLock)) lock.acquire(FUTURES_WAKE_MS)
        watchPendingEntries()
    }

    /** A chat's saved route can still run (D.13): its provider is set up and, when its models are known, offers it. */
    private fun routeUsable(route: dev.clavent.engine.DshRoute): Boolean {
        if (providerOverBudget(route.provider)) return false
        if (route.provider == dev.clavent.engine.DshRoute.DEFAULT.provider) return true
        val spec = dshProviders.catalog().definitions().firstOrNull { it.id == route.provider } ?: return false
        if (spec.requiresKey && !dshProviders.hasKey(spec.id)) return false
        return spec.models.isEmpty() || route.model in spec.models
    }

    private fun providerOverBudget(providerId: String): Boolean {
        val budget = dshProviders.budget(providerId)
        if (budget == dev.clavent.settings.ProviderBudget.UNLIMITED || !::usage.isInitialized) return false
        val (requests, tokens) = usage.dayProvider(java.time.LocalDate.now(), providerId)
        return budget.over(tokens, requests)
    }

    private suspend fun credentialBlockFor(route: dev.clavent.engine.DshRoute): Int? {
        if (providerOverBudget(route.provider)) return R.string.provider_budget_exceeded
        val hasKey = dshProviders.hasKey(route.provider)
        val account = dev.clavent.engine.usesAccount(route.provider, hasKey)
        val needsKey = dshProviders.catalog().definitions().firstOrNull { it.id == route.provider }?.requiresKey ?: true
        val signedIn = if (account) dev.clavent.ui.settings.probeEngine(this).signedIn else null
        return dev.clavent.engine.credentialBlock(account, signedIn, needsKey, hasKey)
    }

    override fun onCreate() {
        super.onCreate()
        // Cold start (perf report #3): in debug builds only, log any disk/network work that still
        // happens on the main thread during startup, so moving it off main stays measurable in logcat.
        // Release builds never install a policy.
        dev.clavent.startup.DebugStrictMode.install(dev.clavent.BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
        }
        dev.clavent.startup.AppIdentity.init(this)
        // Shizuku's user-service args must be configured before anything can call exec()/service():
        // the shell now fails loudly instead of caching an empty ComponentName. Harmless in the
        // :engine process (it only stores BuildConfig strings; no binder is touched here).
        ShizukuShell.configure(
            dev.clavent.BuildConfig.APPLICATION_ID,
            dev.clavent.BuildConfig.DEBUG,
            dev.clavent.BuildConfig.VERSION_CODE,
        )
        // ADR-0063: self-ADB fallback link (only when Shizuku is not ready); no key material touched.
        dev.clavent.selfadb.SelfAdbLink.configure(this)
        // The :engine process only hosts Node (EngineService): none of the app's services, stores or UI state.
        if (getProcessName().endsWith(ENGINE_PROCESS_SUFFIX)) return
        // The same for the process that loads one public page for the site API (ADR-0102).
        if (getProcessName().endsWith(":" + dev.clavent.siteapi.SiteProbeService.PROCESS)) return
        // And for the one that runs a tool the agent wrote (ADR-0109): no key, store or service of the app exists there.
        if (getProcessName().endsWith(":" + dev.clavent.owntool.OwnToolService.PROCESS)) return
        // E3: every user-facing channel exists from the start, so Settings › Notifications can open each one.
        runCatching { dev.clavent.notify.NotificationChannels.ensure(this) }.onFailure { DiagLog.error("notify", "channels", it) }
        // The bubble's status labels resolve through resources (D1).
        val named = dev.clavent.tools.apps.InstalledApps(this)
        dev.clavent.mcp.AgentStatus.init(named::label) { res, args -> getString(res, *args) }
        dev.clavent.engine.ModelDiscovery.init(dev.clavent.BuildConfig.VERSION_NAME).also { legacyMigration() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            DiagLog.error("crash", "Uncaught on ${thread.name}", e)
            previous?.uncaughtException(thread, e)
        }
        settings = AppSettings(this)
        Looks.now = settings.look.value
        // The privileged-shell backend the user picked (Phone control); PrivilegedShells reads it live.
        dev.clavent.selfadb.PrivilegedShells.configure { settings.privilegedBackend.value }
        approvals =
            ApprovalCenter(
                this,
                workMode = { settings.workMode.value },
                log = { tag, message -> DiagLog.log(tag, message) },
                iconRes = R.drawable.ic_stat_clavent,
                channelNameRes = R.string.channel_approvals,
                allowRes = R.string.approve_allow,
                denyRes = R.string.approve_deny,
            )
        // G2/A1: the :policy ApprovalReceiver answers notification taps through this host.
        ApprovalHosts.current =
            object : ApprovalHost {
                override val approvals: ApprovalCenter get() = this@ClaventApp.approvals

                override fun stopEverything() = this@ClaventApp.stopEverything()

                override fun log(
                    tag: String,
                    message: String,
                ) = DiagLog.log(tag, message)
            }
        // G2/A1: the :tools PhoneNotificationListener records and learns through this host.
        dev.clavent.tools.notify.NotificationHosts.current =
            object : dev.clavent.tools.notify.NotificationHost {
                override fun recordNotification(entry: dev.clavent.tools.notify.NotificationEntry) =
                    this@ClaventApp.recordNotification(entry)

                override fun learnFromNotification(
                    pkg: String,
                    media: Boolean,
                    message: Boolean,
                    text: String,
                ) = this@ClaventApp.learnFromNotification(pkg, media, message, text)
            }
        if (settings.workMode.value == dev.clavent.policy.WorkMode.ASK) approvals.setFull(false)
        // UX bulgusu 4: approval cards live only in this process, so approval notifications left over from a dead
        // process can never be answered — cancel them at startup instead of leaving silent buttons in the shade.
        // (Only their count is logged, never their content.)
        runCatching {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            val channel = dev.clavent.policy.ApprovalCenter.CHANNEL
            val leftover = manager.activeNotifications.filter { it.notification.channelId == channel }
            leftover.forEach { manager.cancel(it.id) }
            if (leftover.isNotEmpty()) {
                DiagLog.log("approval", "Cancelled ${leftover.size} stale approval notification(s)")
            }
        }.onFailure { DiagLog.error("approval", "stale approval sweep", it) }
        secrets = SecretStore(this)
        userMemory = dev.clavent.memory.UserMemoryStore(secrets)
        remoteMcp = dev.clavent.mcp.RemoteMcpStore(filesDir)
        checklists = dev.clavent.checklist.ChecklistStore(secrets)
        checklistDrafts = dev.clavent.checklist.ChecklistDrafts(secrets)
        dshProviders = dev.clavent.settings.DshProviders(this, secrets)
        decisions =
            dev.clavent.decision.DecisionHub(
                { settings.decision.value },
                { dev.clavent.decision.deciderFor(settings.decision.value, secrets, dshProviders.catalog().definitions()) },
                appLabel = dev.clavent.tools.apps.InstalledApps(this)::label,
                onUnreachable = { reason -> settings.turnDecisionOff(reason) },
            )
        val navStore = dev.clavent.navpaths.RoomNavPathStore { memoryDb.navPaths() }
        navPaths =
            dev.clavent.navpaths.NavPaths(
                { navStore },
                { settings.decision.value },
                dev.clavent.tools.apps.InstalledApps(this)::label,
            )
        traces = dev.clavent.trace.TraceRecorder(dev.clavent.trace.TraceStore(java.io.File(filesDir, "traces")))
        voice = dev.clavent.voice.VoiceController(this)
        voice.piper = { replySpeaker() }
        voice.piperFailed = { piperVoice.markFailed() }
        voice.piperRelease = { if (localVoice.isInitialized()) piperVoice.release() }
        voice.piperPreload = { piperVoice.preload() }
        dev.clavent.voice.WakeWordService.sync(this)
        audit = dev.clavent.policy.AuditLog(java.io.File(filesDir, "logs/audit.log"))
        // ADR-0063: the self-ADB grant audits through this shared instance, never a second AuditLog.
        dev.clavent.selfadb.SelfAdbLink.configure(this, audit::write)
        // Futures (ADR-0024/0025): store, settings, Binance client, account sync and the order executor.
        // The settings (with their prefs/Keystore reads) build lazily on first use, off the startup path.
        futuresNotifier = dev.clavent.futures.FuturesNotifier(this) { resumed > 0 }
        futuresKeyHealth = dev.clavent.futures.KeyHealth { activeNetworkId() }
        val futuresClient =
            dev.clavent.futures.BinanceFutures(
                dev.clavent.futures.UrlConnectionHttp(),
                { futuresSettings.baseUrl },
                { futuresSettings.credentials() },
                contextMutex = futuresContextMutex,
                health = futuresKeyHealth,
                onKeyAlert = { alert -> runCatching { futuresNotifier.keyRejected(alert) } },
            )
        val futuresSync =
            dev.clavent.futures.AccountSync(
                futuresClient,
                futuresStore,
                { futuresSettings.rules.value },
                System::currentTimeMillis,
            )
        scope.launch(Dispatchers.IO) {
            runCatching {
                val skill =
                    assets.open("dsh-skills/vadeli-analiz/SKILL.md")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                dev.clavent.futures.SkillInstaller.install(java.io.File(filesDir, "home"), skill)
            }.onFailure { DiagLog.error("futures-skill", "install failed", it) }
            runCatching {
                val skill =
                    assets.open("dsh-skills/api-servis-tanimi/SKILL.md")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                dev.clavent.futures.SkillInstaller.install(
                    java.io.File(filesDir, "home"),
                    skill,
                    "api-servis-tanimi",
                )
            }.onFailure { DiagLog.error("api-skill", "install failed", it) }
            runCatching {
                val skill =
                    assets.open("dsh-skills/spor-kaynagi/SKILL.md")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                dev.clavent.futures.SkillInstaller.install(
                    java.io.File(filesDir, "home"),
                    skill,
                    "spor-kaynagi",
                )
            }.onFailure { DiagLog.error("sports-skill", "install failed", it) }
            runCatching {
                val skill =
                    assets.open("dsh-skills/otomasyon-kurucu/SKILL.md")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                dev.clavent.futures.SkillInstaller.install(
                    java.io.File(filesDir, "home"),
                    skill,
                    "otomasyon-kurucu",
                )
            }.onFailure { DiagLog.error("automation-skill", "install failed", it) }
            runCatching {
                val skill =
                    assets.open("dsh-skills/belge-olusturucu/SKILL.md")
                        .bufferedReader(Charsets.UTF_8)
                        .use { it.readText() }
                dev.clavent.futures.SkillInstaller.install(
                    java.io.File(filesDir, "home"),
                    skill,
                    "belge-olusturucu",
                )
            }.onFailure { DiagLog.error("document-skill", "install failed", it) }
            seedBundledSkillLibrary(this@ClaventApp)
            runCatching { futuresSync.sync() }.onFailure { DiagLog.error("futures-sync", "startup sync failed", it) }
        }
        futures =
            dev.clavent.futures.Futures(
                store = futuresStore,
                client = futuresClient,
                sync = futuresSync,
                executor =
                    dev.clavent.futures.OrderExecutor(
                        futuresClient,
                        futuresStore,
                        { futuresSettings.rules.value },
                        { scoped -> futuresSync.sync(scoped) },
                        { symbol -> dev.clavent.futures.loadGateInputData(futuresClient, symbol, dev.clavent.futures.Side.LONG) },
                        audit::write,
                        { event ->
                            if (event is dev.clavent.futures.OrderEvent.AutomaticEntryPending ||
                                event is dev.clavent.futures.OrderEvent.OrderPlaced
                            ) {
                                watchPendingEntries()
                            }
                            if (event is dev.clavent.futures.OrderEvent.EmergencyStopped) futuresSettings.setScanEnabled(false)
                            runCatching {
                                if (event is dev.clavent.futures.OrderEvent.OrderPlaced) {
                                    notifyPositionOpened(event.position, event.demo)
                                } else {
                                    futuresNotifier.order(event)
                                }
                            }
                                .onFailure { DiagLog.error("futures-notify", "order notification failed", it) }
                        },
                        {
                            futuresSettings.setAutoEntry(null)
                            futuresSettings.setScanEnabled(false)
                        },
                        autonomous = { futuresSettings.autoEntryContext.value == it },
                    ) { System.currentTimeMillis() },
                rules = { futuresSettings.rules.value },
                paperLimit = { futuresSettings.paperAnalysisLimit.value },
                onProposal = futuresNotifier::proposal,
                clock = System::currentTimeMillis,
                onProposalSettled = futuresNotifier::clear,
                paperStart = { futuresSettings.paperStart.value.toDouble() },
                paperResetAt = { futuresSettings.paperResetAt.value },
                onStopAdvice = futuresNotifier::stopAdvice,
                onActionAdvice = futuresNotifier::actionAdvice,
            ).apply {
                autoEntryEnabled = { id ->
                    futuresSettings.autoEntryContext.value == id && futuresSettings.scanEnabled.value && !scanPaused()
                }
                scanIntervalMin = { futuresSettings.scanIntervalMin.value }
                agentRules = { this@ClaventApp.agentRules }
                strategyLab = { this@ClaventApp.strategyLab }
                publicMarket = liveFuturesMarket
                globalMarket = dev.clavent.futures.GlobalMarketFeed(dev.clavent.futures.UrlConnectionHttp())::current
                val archive = dev.clavent.futures.MarketArchive(getSharedPreferences("futures_market", MODE_PRIVATE))
                recordMarket = archive::record
                marketHistory = archive::load
                watchlist = { futuresSettings.watchlist.value }
            }
        watchPendingEntries()
        // Every engine approval card: hardline, then the approval center (auto/full mode), audited. Chat sessions are
        // never task sessions, so the task allow-list is empty here.
        dshApprovals =
            dev.clavent.policy.DshApprovals(
                approvals = approvals,
                audit = audit::write,
                taskAllow = { null },
                strings = { res, arg -> if (arg == null) getString(res) else getString(res, arg) },
                dshHome = java.io.File(filesDir, "dsh-home").path,
                engineRoot = java.io.File(filesDir, "engine").path,
                timeoutMs = dev.clavent.policy.DshApprovals.DEFAULT_TIMEOUT_MS,
                ownerGate = ownerGate::allow,
                titleRes = { tool -> dev.clavent.tools.approve.ApproveTool.titleRes(tool) },
            )
        val dshRoute = {
            dev.clavent.engine.DshRoute(
                settings.dshProvider.value,
                settings.dshModel.value,
                settings.dshEffort.value.ifBlank { null },
            )
        }
        dshEngine =
            dev.clavent.engine.EngineConnection(
                this,
                dshApprovals::answer,
                busy = { chat.anyBusy.value },
                route = dshRoute,
                questions = questions,
                launchValues = {
                    val servers = remoteMcp.all()
                    dev.clavent.engine.EngineLaunchValues(
                        phoneMcpToken = dev.clavent.keepalive.TokenStore.get(this),
                        personality = settings.personality.value,
                        providers = dshProviders.engineProviders(),
                        keys = dshProviders.keys(),
                        mcpTokens = dev.clavent.mcp.RemoteMcpTokens(secrets).forServers(servers),
                        remoteMcpServers = servers, lightRoute = lightCode(),
                    )
                },
            )
        dshEngine.wireLimits({ approvals.fullActive.value }) { settings.agentLimits.value }
        scope.launch { learnThinkLevels() }
        chat =
            ChatSession(
                this, { settings.speakReplies.value && resumed > 0 },
                onTurnEnd = { provider, model, cost, tokens ->
                    val now = System.currentTimeMillis()
                    usage.add(dev.clavent.usage.UsageStore.Entry(now, "dsh", model, cost, tokens, provider))
                },
                dshEngine = dshEngine,
                dshRoute = dshRoute,
                onTurnOutcome = { outcome ->
                    modelOutcomes.record(outcome)
                    if (outcome != null && !outcome.ok && dev.clavent.engine.ModelVision.rejected(outcome.error)) {
                        val provider = outcome.route.substringBefore('/')
                        val model = outcome.route.substringAfter('/', "")
                        if (model.isNotBlank()) {
                            dshProviders.profiles.update(provider, model) { profile ->
                                profile.copy(probes = profile.probes + (dev.clavent.engine.ModelFeature.VISION to false))
                            }
                        }
                    }
                },
                credentialCheck = { credentialBlockFor(it) },
                sessionRoute = settings::sessionRoute,
                rememberSessionRoute = settings::rememberSessionRoute,
                routeUsable = ::routeUsable,
                trace = traces,
                voice = voice,
                decisions = decisions,
                navPaths = navPaths,
            ).also { it.memoryAuto = memoryAuto() }
        // ADR-0053: while a lock-screen session is unverified every message tells the model not to share personal things.
        chat.turnPrefix = { ownerGate.lockedNote().orEmpty() }
        chat.approvals = approvals
        chat.backupRoutes = { settings.backupRoutes.value }
        chat.visionRoute = { settings.visionRoute.value }
        mcpSkills =
            dev.clavent.mcp.McpSkills(
                remoteMcp,
                dev.clavent.mcp.RemoteMcpTokens(secrets),
                dev.clavent.chat.SkillShelf(filesDir),
                busy = { chat.anyBusy.value },
                restart = {
                    dshEngine.stop()
                    chat.reload()
                },
                skillDrafts = dev.clavent.chat.SkillDrafts(filesDir),
            )
        scope.launch { chat.current.collect { approvals.quiet.clear() } }
        usage = dev.clavent.usage.UsageStore(java.io.File(filesDir, "usage.json"))
        attachments = Attachments(this)
        bubble = Bubble(this, chat, approvals, onScreenTurn = { agentScreen.userScreenTurn = true })
        // Task-originated phone-mcp decisions go to the same on-device audit log.
        dev.clavent.policy.TaskCalls.shared.audit = audit::write
        // ADR-0064: scoped-grant create/use/revoke/expire lines go to the same audit log.
        dev.clavent.policy.ApprovalGrantsStore.shared(this).audit = audit::write
        // dsh tasks: each run is its own `libdshnode.so` process (never the chat's :engine); its approvals are the
        // task's allow-list after hardline and the engine-file guard, never the approval center.
        val taskEngine =
            dev.clavent.engine.TaskEngine(
                launcher =
                    dev.clavent.engine.TaskEngineLauncher(
                        this,
                        dev.clavent.engine.engineProviders(this, dshProviders),
                        dev.clavent.settings.SecretStore(this),
                        { settings.personality.value },
                        { lightCode() },
                    ),
                decisions = decisions,
                approvalsFor = { allowed ->
                    dev.clavent.policy.DshApprovals.forTask(
                        allowed = allowed,
                        audit = audit::write,
                        dshHome = java.io.File(filesDir, "dsh-home").path,
                        engineRoot = java.io.File(filesDir, "engine").path,
                    )::answer
                },
                taskCalls = dev.clavent.policy.TaskCalls.shared,
                cwd = java.io.File(filesDir, "home").path,
                texts =
                    object : dev.clavent.engine.TaskEngine.Texts {
                        override fun timedOut(seconds: Long) = getString(R.string.task_engine_timed_out, seconds.toInt())

                        override fun engineClosed() = getString(R.string.task_engine_closed)

                        override fun noAnswer() = getString(R.string.task_engine_no_answer)

                        override fun needsCheck(unconfirmed: String?) =
                            listOfNotNull(getString(R.string.task_result_check), unconfirmed).joinToString("\n")

                        override fun notificationFailed() = getString(R.string.task_notification_unconfirmed)
                    },
                log = { DiagLog.log("task-engine", it) },
                route = dshRoute,
                onEvent = { session, event -> chat.recordDshEvent(session, event) },
                onStream = { session, events ->
                    if (!session.startsWith("auto_oneshot-")) {
                        events.forEach {
                            jobSteps.accept(session, it)
                            goals.engine(session, it)
                            opportunity.engine(session, it)
                            exam.engine(session, it)
                        }
                    }
                },
                trace = traces,
                nameOf = ::taskName,
                windowScope = scope,
            )
        taskEngineForStop = taskEngine.also {
            it.agentLimits = { settings.agentLimits.value }
            it.taskLimits = dev.clavent.goals.GoalTalk::limits
        }
        tasks =
            TaskRunner(
                this,
                TaskStore(filesDir), chat.history,
                taskEngine = taskEngine, dshRoute = dshRoute,
                credentialCheck = ::credentialBlockFor,
                chatBusy = { chat.busy.value },
                hold = hold,
                notifications = dev.clavent.tools.notify.NotificationStore.shared.posted,
                alarmIntent = { ctx, id ->
                    Intent(ctx, dev.clavent.automation.AlarmReceiver::class.java)
                        .putExtra(dev.clavent.automation.AlarmReceiver.EXTRA_TASK, id)
                },
                openIntent = { ctx ->
                    Intent(ctx, dev.clavent.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                quietHours = {
                    dev.clavent.notify.QuietHours.active(
                        getSharedPreferences(dev.clavent.notify.QuietHours.PREFS, MODE_PRIVATE),
                    )
                },
            ).also { runner ->
                // An alarm-woken process has no connector engine; KeepAliveService builds it (retried).
                runner.ensureConnectors = { dev.clavent.keepalive.KeepAliveService.start(this@ClaventApp) }
                dev.clavent.automation.bindSelfScheduling(runner, this@ClaventApp)
            }
        agentScreen = AgentScreen(this)
        screenWorkActive =
            kotlinx.coroutines.flow.combine(
                chat.anyBusy,
                tasks.running,
                dev.clavent.policy.TaskCalls.shared.taskRunningFlow,
            ) { busy, taskId, taskRunning -> busy || taskId != null || taskRunning }
                .stateIn(scope, SharingStarted.Eagerly, false)
        PhoneAccessibilityService.targetDisplay = agentScreen::target
        val installed = dev.clavent.tools.apps.InstalledApps(this)
        // Cold start (perf report #3): databases deferred below; the IO pre-open keeps the recovery screen reachable.
        memory =
            dev.clavent.memory.ScreenMemory(
                this, dev.clavent.memory.db.RoomScreenNotes({ memoryDb }),
                enabled = { settings.memoryEnabled.value }, pausedUntil = { settings.memoryPausedUntil.value },
                excluded = { settings.memoryExcluded.value }, label = installed::label,
            )
        PhoneAccessibilityService.onUserScreenEvent = memory::onEvent
        PhoneAccessibilityService.screenActiveFlow = dev.clavent.mcp.AgentStatus.screenActive
        PhoneAccessibilityService.onUserInput = { dev.clavent.unlock.RelockWatcher.shared.userInput() }
        dev.clavent.tools.screen.agentActionHook = { dev.clavent.unlock.RelockWatcher.shared.agentAction() }
        digest =
            dev.clavent.memory.DailyDigest(
                memory.store,
                dev.clavent.memory.db.RoomDigestStore({ memoryDb }),
                ask = { prompt, date ->
                    val day = date.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.getDefault()))
                    tasks.oneShot(prompt, getString(R.string.digest_chat_title, day), light()).let { it.ok to it.text }
                },
            )
        installedApps = installed
        notificationLog = dev.clavent.memory.db.RoomNotificationHistory({ memoryDb })
        budget = dev.clavent.budget.BudgetFile(::budgetDir)
        scope.launch(Dispatchers.IO) { preOpenDatabases() }
        scope.launch(Dispatchers.IO) { moveAgentFolder() }
        scope.launch(Dispatchers.IO) { runCatching { ownTools.offerSeeds() }.onFailure { DiagLog.error("own-tools", "offer", it) } }
        budgetStore = dev.clavent.budget.db.RoomBudgetStore({ budgetDb })
        invest = dev.clavent.invest.RoomInvestRepo(
                { budgetDb },
                dev.clavent.invest.FundPlacesPrefs(this),
                pocket = { money.book.doc().fund?.code },
                pocketChanges = { money.book.state },
            )
        mainMoneyPrefs = dev.clavent.budget.db.MainMoneyPrefs(this)
        mainMoney =
            dev.clavent.budget.MainMoneyService(
                dev.clavent.budget.db.RoomMainMoneyData({ budgetDb }, mainMoneyPrefs) { invest },
                onChange = ::budgetChanged,
                pocket = { runCatching { money.book.plan(java.time.LocalDate.now()).pocket }.getOrDefault(0) },
            )
        healthPrefs = dev.clavent.health.SharedHealthPrefs(this)
        healthDanger = dev.clavent.health.SharedDangerStore(this)
        val healthAlerts = dev.clavent.health.HealthAlertNotifier(this)
        health =
            dev.clavent.health.AlertingHealthRepo(
                dev.clavent.health.db.RoomHealthRepo(
                    { healthDb.dao() },
                    dev.clavent.health.KeystoreFieldCipher(),
                ),
                healthPrefs,
                dev.clavent.health.DangerWatch(healthDanger, say = healthAlerts::danger, quiet = healthAlerts::quiet),
                healthAlerts::post,
            )
        healthBook =
            dev.clavent.health.db.RoomHealthBook(
                { healthDb.bookDao() },
                dev.clavent.health.KeystoreFieldCipher(),
            )
        medNotifier = dev.clavent.health.MedNotifier(this, healthBook)
        scope.launch(Dispatchers.IO) { medNotifier.refresh() }
        waterNotifier =
            dev.clavent.health.WaterNotifier(
                this,
                dev.clavent.health.WaterDesk(
                    health, healthPrefs, dev.clavent.health.SharedWaterStore(this),
                    evening = { dev.clavent.health.WaterPlan.evening(dev.clavent.health.WaterNotifier.quietStart(this)) },
                ),
            )
        weekNotifier =
            dev.clavent.health.WeekNotifier(
                this,
                dev.clavent.health.WeekDesk(health, healthPrefs, dev.clavent.health.SharedWeekStore(this), rest = { trialNotifier.desk.running()?.setup?.outcome == dev.clavent.health.TrialOutcome.PRESSURE }),
            )
        trialNotifier =
            dev.clavent.health.TrialNotifier(
                this,
                dev.clavent.health.TrialDesk(
                    health,
                    healthPrefs,
                    dev.clavent.health.SharedTrialStore(this, dev.clavent.health.KeystoreFieldCipher()),
                    weekAsks = { weekNotifier.desk.look() is dev.clavent.health.WeekAsk.Measure },
                ),
            )
        watchDesk = dev.clavent.health.WatchDesk(health, healthPrefs, dev.clavent.health.SharedWatchStore(this, dev.clavent.health.KeystoreFieldCipher()))
        healthFinder =
            dev.clavent.health.HealthFinder(
                health,
                healthBook,
                healthPrefs::tracked,
                dev.clavent.health.SharedFoundStore(this, dev.clavent.health.KeystoreFieldCipher()),
                say = ::sayFound,
            )
        // Water written anywhere (screen, chat, home screen) takes the question away; collecting starts with one refresh.
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(health.changes(), healthPrefs.version) { rows, switches -> rows to switches }
                .collectLatest {
                    kotlinx.coroutines.delay(WATER_SETTLE_MS)
                    waterNotifier.refresh()
                    weekNotifier.refresh()
                    trialNotifier.refresh()
                    healthFinder.refresh()
                    dev.clavent.health.ui.NormalWidget.refresh(this@ClaventApp, health, healthPrefs::tracked)
                }
        }
        // ADR-0067 §7 + ADR-0076: football from the user's own live-football-api key, plus any
        // agent-managed vault mappings (the mapped source wins for its league).
        val footballVault = dev.clavent.apivault.androidApiVault(this, secrets)
        val sportsExecutor = dev.clavent.apivault.DefaultApiExecutor(footballVault, audit = audit::write)
        val sportsKv = dev.clavent.sports.SharedKv(this)
        val sportsMappings =
            dev.clavent.sports.SportsSourceMappingStore(
                sportsKv,
                audit::write,
                hostOf = { serviceId ->
                    footballVault.service(serviceId)?.let { java.net.URI(it.baseUrl).host }
                },
            )
        val sportsPrefs = dev.clavent.sports.SportsPrefs(sportsKv, BuildConfig.PERSONAL_SPORTS, onFeedNotice = { league, failed ->
            dev.clavent.sports.SportsNotifier(this, proactiveFeed).sourceNotice(league, failed)
        })
        val espn = dev.clavent.sports.EspnSource(sportsPrefs) { url ->
            dev.clavent.invest.price.Http.default.get(dev.clavent.invest.price.HttpRequest(url))
        }
        sports =
            dev.clavent.sports.SportsHub(
                dev.clavent.sports.SourceRouter(
                    dev.clavent.sports.LiveFootballSource(
                        sportsExecutor,
                        footballVault,
                    ),
                    personalSource = { league ->
                        when (sportsPrefs.feed(league)) {
                            "espn" -> espn
                            "off" -> dev.clavent.sports.UnsupportedSource
                            else -> null
                        }
                    },
                    mappedProvider = {
                        sportsMappings.list().map { mapping ->
                            dev.clavent.sports.VaultMappedSource(
                                mapping,
                                sportsExecutor, vault = footballVault,
                                onFetch = { status, count -> sportsMappings.recordFetch(mapping.id, status, count) },
                            )
                        }
                    },
                ),
                sportsPrefs,
                keyPresent = { footballVault.keyPresent(dev.clavent.sports.LiveFootballSource.SERVICE_ID) },
                mappingStore = sportsMappings,
            )
        // Budget limits warn after every write (G): the notifier reads through the same store.
        budgetNotifier =
            dev.clavent.budget.BudgetNotifier(
                this, dev.clavent.budget.BudgetNotifier.current(budgetStore), budgetStore,
            )
        // Months the old Markdown notes still hold; migrated once into budget.db (ADR-0034).
        val legacyMonths = {
            budgetDir().listFiles().orEmpty().mapNotNull { file ->
                Regex("^(\\d{4})-(\\d{2})\\.md$").find(file.name)?.let { m ->
                    runCatching { YearMonth.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull()
                }
            }
        }
        budgetTools =
            dev.clavent.budget.NotesMigrationStore(
                target = budgetStore,
                legacy = budget,
                months = legacyMonths,
                markerFile = File(File(filesDir, "budget"), "migrated-from-notes"),
            )
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            dev.clavent.budget.ActualLeftovers.clean(filesDir, secrets)
            // Run the one-time notes migration now, so the Budget screen shows moved months before any write.
            runCatching { budgetTools.exists(java.time.YearMonth.now()) }
            runCatching { budgetNotifier.check() }.onFailure { dev.clavent.diag.DiagLog.error("Budget", "limit check", it) }
        }
        bankBills = dev.clavent.assistant.BankBills(settings::bankBills, settings::setBankBills)
        val dismissStore =
            dev.clavent.assistant.DismissStore(settings::dismissedSuggestions, settings::setDismissedSuggestions, {
                java.time.LocalDate.now()
            })
        val notifier =
            dev.clavent.assistant.SuggestionNotifier(
                this,
                // Proactive notifies the same moments; with it on, these stay quiet so nothing comes twice (İş 6 §5.4).
                enabled = { settings.suggestionNotifications.value && !settings.proactiveEnabled.value },
                sent =
                    dev.clavent.assistant.DismissStore(settings::notifiedSuggestions, settings::setNotifiedSuggestions, {
                        java.time.LocalDate.now()
                    }),
                seen =
                    dev.clavent.assistant.DismissStore(
                        settings::seenSuggestions,
                        settings::setSeenSuggestions,
                        { java.time.LocalDate.now() },
                    ),
                isDismissed = dismissStore::isDismissed,
                showing = { suggestions.emptyChatVisible },
            )
        suggestions =
            dev.clavent.assistant.SuggestionEngine(
                dev.clavent.tools.notify.NotificationStore.shared,
                hasTodayNotes = dev.clavent.assistant.CachedValue(60_000, android.os.SystemClock::elapsedRealtime) {
                    memory.store.read(java.time.LocalDate.now()).isNotEmpty()
                }::get,
                digestDoneToday = dev.clavent.assistant.CachedValue(60_000, android.os.SystemClock::elapsedRealtime) {
                    digest.digests.has(java.time.LocalDate.now())
                }::get,
                automationCount = { tasks.tasks.value.size },
                dismissals = dismissStore,
                bankBills = bankBills,
                budget = { budgetSignal.get() },
                learnEvents = settings::suggestionEvents,
                saveLearnEvents = settings::setSuggestionEvents,
                claudeLayer =
                    dev.clavent.assistant.ClaudeLayer(
                        enabled = { true },
                        notes = { memory.store.read(java.time.LocalDate.now()) },
                        appLabel = { installed.label(it) ?: it },
                        ask = { tasks.oneShot(it, null, light()).let { r -> r.ok to r.text } },
                        loadCache = { settings.claudeSuggestions() to settings.claudeSuggestionsAt() },
                        saveCache = settings::setClaventSuggestions,
                    ),
                onPublish = {
                    notifier.onPublish(it)
                    dev.clavent.quick.ClaventWidget.refresh(this, it.firstOrNull())
                },
            )
        // The old Obsidian notes move into Room once (ADR-0035); then the last day of notifications comes back, so cards
        // survive a restart (not re-emitted: no automation runs).
        scope.launch(Dispatchers.IO) {
            runCatching { vault.run() }.onFailure { DiagLog.error("memory", "vault migration", it) }
            runCatching { dev.clavent.tools.notify.NotificationStore.shared.restore(notificationLog.recent(java.time.Instant.now())) }
                .onFailure { DiagLog.error("notif-log", "restore", it) }
            suggestions.refresh()
        }
        runCatching { ShizukuShell.init() }.onFailure { DiagLog.error("shizuku", "init", it) }
        dev.clavent.tools.otp.OtpOffer.start(
            this,
            scope,
            dev.clavent.tools.notify.NotificationStore.shared,
        ) { settings.otpOffer.value }
        // An app muted on the background screen when the previous process died gets its audio back once Shizuku is up (8.1).
        scope.launch(Dispatchers.IO) {
            ShizukuShell.state.first { it == dev.clavent.shizuku.ShizukuState.READY }
            agentScreen.restoreLeftover()
        }

        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                // The bubble hides over our own screens (main app and the quick chat sheet), where it would only cover the chat.
                override fun onActivityResumed(activity: Activity) {
                    resumed++
                    if (ownsChat(activity)) bubble.setSuppressed(true)
                    if (::voice.isInitialized) voice.setForeground(true)
                }

                override fun onActivityPaused(activity: Activity) {
                    resumed--
                    if (ownsChat(activity)) bubble.setSuppressed(false)
                    // Voice belongs to a visible chat: cancel the microphone, mute and release TTS when the last one pauses.
                    // A live talk (ADR-0105) keeps it: its own service shows that the microphone is in use.
                    if (resumed <= 0 && !liveTalk && ::voice.isInitialized) voice.setForeground(false)
                }

                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: Bundle?,
                ) = Unit

                override fun onActivityStarted(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        scope.launch { chat.replies.collect { if (resumed <= 0 && !liveTalk) notifyReply(it) } }
        startWorkingNotice()
        startScreenUnlock()
        if (BuildConfig.DEBUG) runDebugProbe()
        // A display is shared by all chat sessions and scheduled work. Switching tabs cannot end its lease.
        scope.launch {
            var wasBusy = false
            screenWorkActive.collect { busy ->
                if (wasBusy && !busy) agentScreen.userScreenTurn = false
                wasBusy = busy
            }
        }
        scope.launch(Dispatchers.IO) {
            releaseIdleScreen(screenWorkActive, agentScreen.displayId) { id ->
                try {
                    agentScreen.endTurn(id, ::screenInUse)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagLog.error("agentscreen", "turn end policy failed", e)
                    false
                }
            }
        }
        startProactive(futuresStore, futuresSync)
    }

    /**
     * A bill-looking notification: a finance app's is recorded as today; one from any other source (SMS, Telegram,
     * e-mail, operator apps) is recorded only if the decision model, when on, agrees it is a bill and not an ad (§5.5).
     */
    private fun recordBill(
        e: dev.clavent.tools.notify.NotificationEntry,
        label: String?,
    ) {
        if (!dev.clavent.assistant.SuggestionRules.isBill(e.title, e.text)) return
        if (dev.clavent.policy.Hardline.isFinancialApp(e.packageName, label) || !settings.decision.value.enabled) {
            bankBills.record(e.packageName, e.postTime)
            return
        }
        scope.launch(
            Dispatchers.IO,
        ) { if (proactiveGate.isBill(e.packageName, e.title, e.text)) bankBills.record(e.packageName, e.postTime) }
    }

    /** The running task engine, for the user's Stop (D.14). */
    internal val jobSteps = dev.clavent.ui.JobSteps()

    internal fun stopTask(id: String) {
        taskEngineForStop?.stop(id, getString(R.string.chat_stopped))
    }

    internal fun stopBackgroundJob() {
        // Or the exam would ask the same job once more.
        if (tasks.running.value?.startsWith(dev.clavent.exam.EXAM) == true) exam.stop()
        taskEngineForStop?.stopAll(getString(R.string.chat_stopped))
    }

    private var taskEngineForStop: dev.clavent.engine.TaskEngine? = null

    /** What the app looks like, from the next frame on. */
    fun setLook(look: AppSettings.Look) {
        settings.setLook(look)
        Looks.now = look
    }

    /** Stop in a chat: this turn, or everything while Clavent is held by Pause. */
    fun stopTurn() = if (dev.clavent.mcp.PauseGate.shared.paused.value) stopEverything() else chat.stop()

    /**
     * The user's Stop from the working notification, or a pause that ran out (D.14): held calls are released as
     * stopped, every working chat and background job stops, tasks waiting their turn are taken off the queue (or the
     * next one would start right away) and every running task ends.
     */
    fun stopEverything() {
        dev.clavent.live.LiveDesk.stop()
        dev.clavent.mcp.PauseGate.shared.stop()
        exam.stop()
        chat.stopAll()
        // An unreadable queue must not keep the running task from stopping.
        runCatching { tasks.cancelQueued() }.onFailure { DiagLog.error("stop", "queued runs not cancelled", it) }
        taskEngineForStop?.stopAll(getString(R.string.chat_stopped))
    }

    /** Called by the policy engine when a screen tool meets the lock screen; only agent calls may unlock (ADR-0042). */
    suspend fun unlockForAgent(): Boolean =
        ownerGate.mayAutoUnlock() &&
            dev.clavent.unlock.isAgentCall(kotlinx.coroutines.currentCoroutineContext()) &&
            unlocker.unlock() == dev.clavent.unlock.UnlockOutcome.UNLOCKED

    private fun screenInUse(): Boolean =
        screenWorkActive.value || chat.runs.value.any { it.busy.value } || tasks.running.value != null ||
            dev.clavent.policy.TaskCalls.shared.taskRunningFlow.value

    private fun startScreenUnlock() {
        val watcher = dev.clavent.unlock.RelockWatcher.shared
        unlocker =
            dev.clavent.unlock.ScreenUnlocker(
                dev.clavent.unlock.AndroidUnlockDevice(this) {
                    PhoneAccessibilityService.instance?.let { svc ->
                        object : dev.clavent.unlock.UnlockAccessibility {
                            override fun keyguardNodes() = svc.keyguardNodes()

                            override suspend fun swipe(
                                x1: Float,
                                y1: Float,
                                x2: Float,
                                y2: Float,
                                durationMs: Long,
                                displayId: Int,
                            ): Boolean = svc.swipe(x1, y1, x2, y2, durationMs, displayId)

                            override suspend fun tap(
                                x: Float,
                                y: Float,
                                long: Boolean,
                                displayId: Int,
                            ): Boolean = svc.tap(x, y, long, displayId)
                        }
                    }
                },
                enabled = { settings.unlockEnabled.value },
                pin = { secrets.get(dev.clavent.unlock.UNLOCK_PIN) },
                onWrongPin = {
                    settings.setUnlockEnabled(false)
                    notifyUnlockFailed()
                },
                onUnlocked = watcher::unlockedByUs,
                audit = { line ->
                    audit.write(line)
                    dev.clavent.unlock.unlockStatus(line, System.currentTimeMillis())?.let(settings::setLastUnlock)
                },
            )
        val lockReceiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(
                    context: android.content.Context,
                    intent: Intent,
                ) = watcher.screenOff()
            }
        registerReceiver(lockReceiver, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        // ADR-0053: the owner unlocking the phone themself ends a lock-screen session's wait; Clavent's own PIN unlock does not.
        val presentReceiver =
            object : android.content.BroadcastReceiver() {
                override fun onReceive(
                    context: android.content.Context,
                    intent: Intent,
                ) {
                    if (!watcher.ours) ownerGate.ownerPresent()
                }
            }
        registerReceiver(presentReceiver, android.content.IntentFilter(Intent.ACTION_USER_PRESENT))
        val busy = screenWorkActive
        val driver =
            dev.clavent.unlock.RelockDriver(
                watcher,
                lock = {
                    when {
                        PhoneAccessibilityService.instance?.lockScreen() == true -> "a11y"
                        runCatching { ShizukuShell.exec("input keyevent 223", 5_000).code == 0 }.getOrDefault(false) -> "shizuku"
                        else -> null
                    }
                },
                audit = audit::write,
            )
        scope.launch { driver.run(busy) }
    }

    private fun notifyUnlockFailed() {
        val open =
            PendingIntent.getActivity(
                this,
                3,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat.Builder(this, "tasks")
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(getString(R.string.unlock_failed_title))
                .setContentText(getString(R.string.unlock_failed_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.unlock_failed_text)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(UNLOCK_FAILED_ID, n) }
    }

    private fun startWorkingNotice() {
        dev.clavent.mcp.PauseGate.shared.onExpire = { scope.launch { stopEverything() } }
        val notifier = dev.clavent.quick.WorkingNotifier(this)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                chat.anyBusy,
                dev.clavent.mcp.AgentStatus.status,
                chat.steps,
                approvals.pending,
                dev.clavent.mcp.PauseGate.shared.paused,
            ) { busy, status, steps, pending, paused ->
                dev.clavent.quick.workingLine(busy, status, steps, waiting = pending.isNotEmpty(), paused = paused)
            }.distinctUntilChanged().collect { line -> if (line == null) notifier.cancel() else notifier.show(line) }
        }
    }

    /** What the weekly look settled goes through Proaktif's own switches and daily limit; the line says nothing about health values. */
    private fun sayFound(): Boolean {
        val open = settings.proactiveEnabled.value && settings.mindShares.value[dev.clavent.signal.Area.HEALTH] != dev.clavent.signal.Share.OFF
        if (!open) return true
        return ::mind.isInitialized && mind.tell("health-found", getString(R.string.health_found_notify), dev.clavent.ui.nav.Destination.HEALTH.name)
    }

    /** İş 6 (spec 2026-11-28-proactive-design): the Proactive feed, its gate, and the loops that feed it. */
    private fun startProactive(
        futuresStore: dev.clavent.futures.FuturesStore,
        futuresSync: dev.clavent.futures.AccountSync,
    ) {
        proactiveFeed = dev.clavent.proactive.ProactiveFeed(java.io.File(filesDir, "proactive"))
        val notifier =
            dev.clavent.proactive.ProactiveNotifier(
                this,
                openIntent = { ctx, dest ->
                    Intent(ctx, dev.clavent.MainActivity::class.java)
                        .apply { if ("://" in dest) setData(android.net.Uri.parse(dest)) else putExtra(dev.clavent.MainActivity.EXTRA_TAB, dest) }
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                iconRes = R.drawable.ic_stat_clavent,
            )
        val store = dev.clavent.tools.notify.NotificationStore.shared
        val quietPrefs = getSharedPreferences("settings", MODE_PRIVATE)
        val sent =
            dev.clavent.assistant.DismissStore(settings::proactiveSent, settings::setProactiveSent, { java.time.LocalDate.now() })
        mind = dev.clavent.mind.MindHost(this, notifier, { sent.todayIds().size }, sent::dismiss)
        proactive =
            dev.clavent.proactive.ProactiveEngine(
                feed = proactiveFeed,
                gate = proactiveGate,
                text = dev.clavent.proactive.ProactiveText { id, args -> getString(id, *args.toTypedArray()) },
                notifier = notifier::post,
                inputs =
                    dev.clavent.proactive.ProactiveInputs(
                        // Orion t10: its own reminders are in the store for notif_read, never a proactive input.
                        notifications = { store.recent(NOTIFICATION_WINDOW).filter { it.packageName != packageName } },
                        isPosted = store::isPosted,
                        dialers = dev.clavent.assistant.SuggestionRules.DIALER_PACKAGES,
                        month = { budgetStore.read(java.time.YearMonth.now()) },
                        pool = { poolReader.read(java.time.YearMonth.now(), java.time.LocalDate.now()) },
                        equity = {
                            val keyed = futuresSettings.hasCredentials()
                            if (keyed) futuresSync.sync().equity else null
                        },
                        monthSavingShown = settings::proactiveMonthSavingShown,
                        setMonthSavingShown = settings::setProactiveMonthSavingShown,
                        lastEquity = settings::proactiveLastEquity,
                        setLastEquity = settings::setProactiveLastEquity,
                    ),
                enabled = { settings.proactiveEnabled.value },
                sources = { settings.proactiveSources.value },
                limit = { settings.proactiveNotifyLimit.value },
                quiet = { dev.clavent.notify.QuietHours.active(quietPrefs) },
                appShowing = { showing },
                sent = sent,
                apps = { settings.proactiveApps.value ?: emptySet() },
            )
        tasks.onFeedResult = { task, result -> scope.launch(Dispatchers.IO) { proactive.onTaskResult(task, result) } }
        // Unread chats need time to pass with no new notification, so the light run also has its own clock.
        scope.launch(Dispatchers.IO) {
            var lastHeavy = 0L
            while (true) {
                if (!settings.proactiveEnabled.value || hold.held) {
                    settings.proactiveEnabled.first { it }
                    hold.awaitOpen()
                    continue
                }
                runCatching { proactive.runLight() }.onFailure { DiagLog.error("proactive", "light", it) }
                if (System.currentTimeMillis() - lastHeavy >= HEAVY_EVERY_MS) {
                    runCatching { proactive.runHeavy() }.onFailure { DiagLog.error("proactive", "heavy", it) }
                    runCatching { habitEngine.runOnce() }.onFailure { DiagLog.error("proactive", "habits", it) }
                    lastHeavy = System.currentTimeMillis()
                }
                kotlinx.coroutines.delay(LIGHT_EVERY_MS)
            }
        }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        scope.launch(Dispatchers.IO) {
            store.posted.debounce(POSTED_DEBOUNCE_MS).collect {
                if (hold.held) return@collect
                runCatching { proactive.runLight() }.onFailure { e -> DiagLog.error("proactive", "posted", e) }
            }
        }
    }

    /**
     * Debug builds only: runs files/direct-probe.sh (placed with `adb run-as`) under the app's own sandbox and seccomp
     * filter, which `run-as` does not have, and logs its output. For trying engine launch variants without a rebuild.
     */
    private fun runDebugProbe() {
        // files/debug-prompt.txt (placed with `adb run-as`): sent once as a new chat, so the engine can be tested on a locked phone.
        java.io.File(filesDir, "debug-prompt.txt").takeIf { it.isFile }?.let { file ->
            val text = file.readText().trim()
            file.delete()
            if (text.isNotEmpty()) {
                scope.launch {
                    chat.newChat()
                    chat.send(text)
                }
            }
        }
        val script = java.io.File(filesDir, "direct-probe.sh").takeIf { it.isFile } ?: return
        kotlin.concurrent.thread(name = "debug-probe", isDaemon = true) {
            runCatching {
                val p =
                    ProcessBuilder("/system/bin/sh", script.path).redirectErrorStream(true)
                        .apply { environment()["NATIVE_LIB_DIR"] = applicationInfo.nativeLibraryDir }.start()
                p.inputStream.bufferedReader().forEachLine { DiagLog.log("probe", it.take(400)) }
                DiagLog.log("probe", "exit ${p.waitFor()}")
            }.onFailure { DiagLog.error("probe", "failed", it) }
        }
    }

    private fun ownsChat(activity: Activity) = activity is MainActivity || activity is dev.clavent.quick.QuickChatActivity

    private fun notifyReply(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REPLIES, getString(R.string.channel_replies), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            PendingIntent.getActivity(
                this,
                1,
                Intent(
                    this,
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.CHAT.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat.Builder(this, CHANNEL_REPLIES)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(getString(R.string.reply_title))
                .setContentText(text.take(200))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(3000)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(replyAction())
                .build()
        manager.notify(REPLY_ID, n)
    }

    /** "Yanıtla" with an inline text field, so a follow-up does not need the app opened. */
    private fun replyAction(): NotificationCompat.Action {
        val intent =
            Intent(this, dev.clavent.quick.ReplyReceiver::class.java)
                .putExtra(dev.clavent.quick.ReplyReceiver.EXTRA_ID, REPLY_ID)
                .putExtra(dev.clavent.quick.ReplyReceiver.EXTRA_CHANNEL, CHANNEL_REPLIES)
        // Mutable: the system writes the typed text into this intent.
        val pending = PendingIntent.getBroadcast(this, 2, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val input =
            androidx.core.app.RemoteInput.Builder(
                dev.clavent.quick.ReplyReceiver.KEY_TEXT,
            ).setLabel(getString(R.string.reply_hint)).build()
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_clavent, getString(R.string.reply_action), pending)
            .addRemoteInput(input).setAllowGeneratedReplies(false).build()
    }

    /** Android's id for the active network: it changes when the phone moves between Wi-Fi and mobile data or reconnects. */
    private fun activeNetworkId(): String? {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        return cm.activeNetwork?.networkHandle?.toString()
    }

    private companion object {
        const val NOTIFICATION_WINDOW = 200
        const val LIGHT_EVERY_MS = 10 * 60 * 1000L
        const val HEAVY_EVERY_MS = 60 * 60 * 1000L
        const val POSTED_DEBOUNCE_MS = 30_000L
        const val CHANNEL_REPLIES = "replies"
        const val REPLY_ID = 2
        const val UNLOCK_FAILED_ID = 3

        /** android:process of EngineService in the manifest. */
        const val ENGINE_PROCESS_SUFFIX = ":engine"
    }

    /** Today's budget number for the widget; re-read at most once a minute, and right after a budget tool writes. */
    val budgetToday by lazy {
        dev.clavent.assistant.CachedValue<dev.clavent.budget.Pool?>(60_000, android.os.SystemClock::elapsedRealtime) {
            runCatching { poolReader.read(java.time.YearMonth.now(), java.time.LocalDate.now()) }.getOrNull()
        }
    }

    /** The single pool (spec 2026-12-06): every daily budget number is read through it. */
    val poolReader: dev.clavent.budget.PoolReader by lazy {
        dev.clavent.budget.PoolReader(
            carried = mainMoney::carried,
            month = { ym -> budgetTools.read(ym) },
            recurring = { runCatching { budgetStore.recurring() }.getOrDefault(emptyList()) },
            share = mainMoneyPrefs,
            plan = { money.book.plan(it) },
        )
    }

    /** The main balance for the widget and the day strip; re-read at most once a minute, and after every budget write. */
    val mainMoneyToday by lazy {
        dev.clavent.assistant.CachedValue<Long?>(60_000, android.os.SystemClock::elapsedRealtime) {
            runCatching { mainMoney.balance() }.getOrNull()
        }
    }

    /** What the budget cards need (month start, income unknown). */
    val budgetSignal by lazy {
        dev.clavent.assistant.CachedValue<dev.clavent.assistant.BudgetSignal?>(60_000, android.os.SystemClock::elapsedRealtime) {
            runCatching {
                val ym = java.time.YearMonth.now()
                val m = budgetTools.read(ym)
                dev.clavent.assistant.BudgetSignal(
                    lastMonthExists = budgetTools.exists(ym.minusMonths(1)),
                    incomeKnown = poolReader.read(ym, java.time.LocalDate.now()).known,
                    entriesThisMonth = m.entries.size,
                )
            }.getOrNull()
        }
    }

    /** A budget tool wrote: the widget number and the cards follow at once. */
    fun budgetChanged() {
        budgetToday.invalidate()
        mainMoneyToday.invalidate()
        checkBudgetLimits()
        budgetSignal.invalidate()
        dev.clavent.quick.ClaventWidget.refresh(this, currentTopSuggestion())
        if (::suggestions.isInitialized) suggestions.refresh()
    }

    /** G: warns about category limits off the main thread; a failure is logged without content. */
    fun checkBudgetLimits() {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { budgetNotifier.check() }.onFailure { dev.clavent.diag.DiagLog.error("Budget", "limit check", it) }
        }
    }

    /** The widget's top suggestion; null before the engine exists or has published. */
    fun currentTopSuggestion(): dev.clavent.assistant.Suggestion? =
        if (::suggestions.isInitialized) suggestions.suggestions.value.firstOrNull() else null

    /** What the app map learned about each app (2026-12-06): on the device only, never logged. */
    val atlasLearned by lazy { dev.clavent.ui.chat.AtlasLearnedStore(java.io.File(noBackupFilesDir, "atlas_learned.json")) }

    /**
     * The notification listener saw a media or messaging notification (off the main thread): the map learns the title
     * played or the person written with. Finance apps, codes and amounts, excluded apps and Clavent itself teach nothing;
     * the message text is never read here.
     */
    fun learnFromNotification(
        pkg: String,
        media: Boolean,
        message: Boolean,
        title: String,
    ) {
        if (!media && !message || !::installedApps.isInitialized) return
        val label = installedApps.label(pkg)
        if (!dev.clavent.memory.NotificationLog.allowed(pkg, label, packageName, settings.memoryExcluded.value)) return
        if (dev.clavent.memory.NotificationLog.sensitive(pkg, label, title, "")) return
        val kind = if (media) dev.clavent.ui.chat.AtlasLearning.Kind.MEDIA else dev.clavent.ui.chat.AtlasLearning.Kind.CONTACT
        val value =
            if (media) dev.clavent.ui.chat.AtlasLearning.clean(title) else dev.clavent.ui.chat.AtlasLearning.contact(title, label)
        atlasLearned.observe(pkg, kind, value ?: return)
    }

    /** The user sent [text] from the chat: a short request that names an installed app is learned for that app. */
    fun learnFromPrompt(text: String) {
        val prompt = dev.clavent.ui.chat.AtlasLearning.prompt(text) ?: return
        if (!::installedApps.isInitialized) return
        val apps = installedApps
        scope.launch(Dispatchers.IO) {
            runCatching {
                apps.launchable()
                    .filter { a ->
                        dev.clavent.ui.chat.AtlasLearning.mentions(prompt, a.label) &&
                            dev.clavent.memory.NotificationLog.allowed(
                                a.packageName,
                                a.label,
                                packageName,
                                settings.memoryExcluded.value,
                            ) &&
                            !dev.clavent.memory.NotificationLog.sensitive(a.packageName, a.label, "", prompt)
                    }
                    .forEach { a -> atlasLearned.observe(a.packageName, dev.clavent.ui.chat.AtlasLearning.Kind.ASKED, prompt) }
            }
        }
    }

    fun recordNotification(e: dev.clavent.tools.notify.NotificationEntry) {
        if (!::notificationLog.isInitialized) return
        val label = installedApps.label(e.packageName)
        // Finance apps, and money or one-time codes from any app (bank SMS arrive through Messages), never reach the vault;
        // a bill among them keeps only its app and time.
        if (dev.clavent.memory.NotificationLog.sensitive(e.packageName, label, e.title, e.text)) {
            recordBill(e, label)
            money.recordBank(e, label)
            return
        }
        if (!settings.memoryEnabled.value) return
        if (dev.clavent.memory.NotificationLog.isCatchUp(e.postTime, startedAt)) return
        if (!dev.clavent.memory.NotificationLog.allowed(e.packageName, label, packageName, settings.memoryExcluded.value)) return
        notificationLog.append(e, label ?: e.packageName)
    }

    /**
     * Set when a Room database cannot open at startup (report §4.7): MainActivity shows the recovery
     * screen instead of the app. The databases now open deferred (see [preOpenDatabases]), so this is
     * normally set from the IO pre-open shortly after startup. The broken file is never deleted.
     */
    val startupFailure = kotlinx.coroutines.flow.MutableStateFlow<dev.clavent.startup.StartupFailure?>(null)

    /** The draft a chat notice asks the MCP and skills page to preview on its next opening (consumed once). */
    val skillDraftOpen = dev.clavent.ui.settings.SkillDraftHandoff()

    // Cold start (perf report #3): the three Room databases, built on first access only. Wiring above
    // passes `{ memoryDb }`/`{ budgetDb }`/`{ healthDb }` providers to the stores, so none of this runs
    // during onCreate; preOpenDatabases() forces the real file open on IO for the recovery screen.
    private val memoryDbDeferred =
        dev.clavent.startup.DeferredDatabase(
            "memory.db",
            onFailure = { failure, e -> reportDatabaseFailure(failure, e) },
            open = { dev.clavent.memory.db.MemoryDatabase.open(this) },
            forceOpen = { it.openHelper.writableDatabase },
        )
    private val budgetDbDeferred =
        dev.clavent.startup.DeferredDatabase(
            "budget.db",
            onFailure = { failure, e -> reportDatabaseFailure(failure, e) },
            open = { dev.clavent.budget.db.BudgetDatabase.open(this) },
            forceOpen = { it.openHelper.writableDatabase },
        )
    private val healthDbDeferred =
        dev.clavent.startup.DeferredDatabase(
            "health.db",
            onFailure = { failure, e -> reportDatabaseFailure(failure, e) },
            open = { dev.clavent.health.db.HealthDatabase.open(this) },
            forceOpen = { it.openHelper.writableDatabase },
        )

    /** The agent's Download folder took the app's new name; its files follow once, only counted in the log. */
    private fun moveAgentFolder() {
        runCatching { AgentFolder.moveFormer(android.os.Environment.getExternalStorageDirectory()) }
            .onSuccess { if (it > 0) DiagLog.log("files", "Moved $it entries into ${AgentFolder.PATH}") }
            .onFailure { DiagLog.error("files", "moving the agent folder", it) }
    }

    private fun preOpenDatabases() {
        memoryDbDeferred.preOpen()
        budgetDbDeferred.preOpen()
        healthDbDeferred.preOpen()
    }

    private fun reportDatabaseFailure(
        failure: dev.clavent.startup.StartupFailure,
        e: Throwable,
    ) {
        startupFailure.value = failure
        DiagLog.error("startup", "database ${failure.database} failed to open", e)
    }

    /** The futures store + its context mutex, shared by [futuresSettings] and the futures stack (lazy). */
    private val futuresStore: dev.clavent.futures.SqliteFuturesStore by lazy {
        dev.clavent.futures.SqliteFuturesStore(this)
    }
    private val futuresContextMutex = kotlinx.coroutines.sync.Mutex()

    private fun createFuturesSettings(): dev.clavent.futures.FuturesSettings =
        dev.clavent.futures.FuturesSettings(
            getSharedPreferences("futures", MODE_PRIVATE),
            secrets,
            futuresStore,
            futuresContextMutex,
        )

    /**
     * Engine warm-up sequencing (perf report #4): on the first frame, wait (on IO) for the phone-mcp
     * server to be bound and verified, then warm the engine. KeepAliveService starts the server from
     * MainActivity.onCreate, so by the first frame it is normally already bound; the wait uses the
     * same attempt budget as the engine launch's own probe, and a server that never verifies still
     * warms up (the launch probe then falls back exactly as before).
     */
    private val engineWarmUpSequencer =
        dev.clavent.startup.EngineWarmUpSequencer(
            scope,
            awaitPhoneMcpBound = {
                val token = dev.clavent.keepalive.TokenStore.get(this@ClaventApp)
                val portFile = java.io.File(filesDir, dev.clavent.mcp.PhoneMcpEndpoint.FILE_NAME)
                runCatching {
                    dev.clavent.mcp.PhoneMcpWait.awaitVerifiedAsync(
                        readPort = { dev.clavent.mcp.PhoneMcpEndpoint.readPort(portFile) },
                        probe = { port -> dev.clavent.mcp.PhoneMcpEndpoint.probe(port, token) },
                    ) != null
                }.getOrDefault(false)
            },
            warmUp = { if (::chat.isInitialized) chat.warmUp() },
            startupFailed = { startupFailure.value != null },
        )

    /** Called by MainActivity once the first frame is posted: warms the engine behind the phone-mcp bind. */
    fun warmUpEngineAfterFirstFrame() = engineWarmUpSequencer.onFirstFrame()

    /** MCP is shared across runs. Prefer text if concurrent callers disagree about image support. */
    fun screenImagesAllowed(): Boolean {
        if (!::chat.isInitialized) return false
        val specs = dshProviders.catalog().definitions().associateBy { it.id }
        val active = chat.runs.value.filter { it.busy.value }.map { it.screenRoute() }
        return active.ifEmpty { listOf(primaryRoute()) }.all { route ->
            val spec = specs[route.provider] ?: return@all false
            dev.clavent.engine.ModelVision.resolve(route.model, spec.vision, spec.visionByModel) == true
        }
    }

    /** The Ana (main) route from settings, for role resolution (ROADMAP 3b-2). */
    private fun primaryRoute(): dev.clavent.engine.DshRoute =
        dev.clavent.engine.DshRoute(
            settings.dshProvider.value,
            settings.dshModel.value,
            settings.dshEffort.value.ifBlank { null },
        )

    /** What the user calls the task [id]; the app's own small jobs share one name. */
    fun taskName(id: String): String =
        when {
            id == "futures-scan" -> getString(R.string.futures_scan_title)
            id.startsWith(dev.clavent.exam.EXAM) -> getString(R.string.exam_run_name)
            else ->
                tasks.runHistory.value.firstOrNull { (it.request.chainId ?: it.request.id) == id }?.request?.name
                    ?: tasks.tasks.value.firstOrNull { it.id == id }?.name
        }?.takeIf(String::isNotBlank) ?: getString(R.string.trace_small)

    /** The Hafif (light) route, falling back to Ana; the small internal one-shot jobs run on it. */
    fun light(): dev.clavent.engine.DshRoute =
        dev.clavent.engine.resolveRoleRoute(settings.lightRoute.value, primaryRoute(), ::routeUsable)

    /** The Hafif route encoded for engine launch values (the session-title model), or null when unset. */
    fun lightCode(): String? = settings.lightRoute.value?.let(dev.clavent.engine.SessionRouteCodec::encode)

    /** ADR-0070: the performance-baseline store; first access also wires the tool-latency sink. */
    val perf: dev.clavent.perf.PerfStore by lazy {
        dev.clavent.perf.PerfStore(java.io.File(filesDir, "perf-baseline.json")).also { store ->
            dev.clavent.mcp.McpHandler.latencyRecorder = { name, ms -> store.addToolLatency(name, ms) }
        }
    }

    // ---- Habit proposals (local detector, Proactive feed + Today) and the written morning/evening digest. ----

    /** Written digests (filesDir/written-digest): the latest entry feeds Today's card and the slot schedule. */
    val writtenDigestStore by lazy {
        dev.clavent.memory.FileWrittenDigestStore(java.io.File(filesDir, "written-digest"))
    }

    private val writtenDigestNotifier by lazy { dev.clavent.notify.WrittenDigestNotifier(this) }

    /** Habit-proposal memory (prefs JSON): snoozes, never-again and accepted patterns, the daily rate limit. */
    fun habitMemory(): dev.clavent.proactive.HabitMemory {
        return dev.clavent.proactive.HabitMemoryCodec.decode(settings.habitMemoryJson())
    }

    fun saveHabitMemory(memory: dev.clavent.proactive.HabitMemory) {
        settings.setHabitMemoryJson(dev.clavent.proactive.HabitMemoryCodec.encode(memory))
    }

    /** "Şimdi değil" on a habit card: quiet for a week, then the pattern may be proposed again. */
    fun snoozeHabit(key: String) {
        saveHabitMemory(
            dev.clavent.proactive.HabitMemoryCodec.snoozed(habitMemory(), key, java.time.LocalDate.now()),
        )
    }

    /** "Bir daha önerme" on a habit card: the pattern never comes back. */
    fun neverHabit(key: String) {
        saveHabitMemory(dev.clavent.proactive.HabitMemoryCodec.never(habitMemory(), key))
    }

    /** "Kur" on a habit card: the user set it up (or dismissed the editor accepting the pattern). */
    fun acceptHabit(key: String) {
        saveHabitMemory(dev.clavent.proactive.HabitMemoryCodec.accepted(habitMemory(), key))
    }

    /** The habit engine: one local proposal a day into the Proactive feed (no model call, no notification). */
    val habitEngine by lazy {
        dev.clavent.proactive.HabitEngine(
            feed = proactiveFeed,
            text =
                dev.clavent.proactive.HabitText(
                    { id, args -> getString(id, *args.toTypedArray()) },
                    { id, n -> resources.getQuantityString(id, n, n) },
                ),
            inputs =
                dev.clavent.proactive.HabitInputs(
                    signals = { habitSignals() },
                    loadMemory = { habitMemory() },
                    saveMemory = { saveHabitMemory(it) },
                    label = { installedApps.label(it) ?: it },
                ),
            enabled = { settings.proactiveEnabled.value },
        )
    }

    /**
     * On-device habit signals: usage-access foreground events (empty without the grant), the chats' first texts
     * (ChatHistory titles) and the audit log's tool runs. Everything stays on the phone (the local filter).
     */
    private fun habitSignals(): dev.clavent.proactive.HabitSignals {
        val now = System.currentTimeMillis()
        val from = now - java.time.Duration.ofDays(dev.clavent.proactive.HabitDetector.WINDOW_DAYS).toMillis()
        val foreground =
            runCatching {
                val usm = getSystemService(android.app.usage.UsageStatsManager::class.java)
                val event = android.app.usage.UsageEvents.Event()
                val stream = usm.queryEvents(from, now)
                val out = mutableListOf<dev.clavent.proactive.HabitEvent>()
                while (stream.hasNextEvent()) {
                    stream.getNextEvent(event)
                    if (event.eventType == dev.clavent.tools.system.UsageSummary.RESUMED) {
                        out += dev.clavent.proactive.HabitEvent(event.packageName, event.timeStamp)
                    }
                }
                out
            }.getOrDefault(emptyList())
        val chats =
            runCatching {
                chat.history.list().filter { !it.system && it.title.isNotBlank() }
                    .map { dev.clavent.proactive.HabitEvent(it.title, it.modified) }
            }.getOrDefault(emptyList())
        val auditLines =
            runCatching { java.io.File(filesDir, "logs/audit.log").readLines() }.getOrDefault(emptyList())
        val enabledTasks = runCatching { tasks.tasks.value }.getOrDefault(emptyList()).filter { it.enabled }
        return dev.clavent.proactive.HabitSignals(
            foreground = foreground,
            chats = chats,
            auditLines = auditLines,
            existingPackages = enabledTasks.mapNotNull { it.trigger.packageName }.toSet(),
            existingPrompts = enabledTasks.map { it.prompt },
        )
    }

    /**
     * Writes the morning/evening digest when a slot is due (WrittenDigestSchedule: off slots and already-sent
     * slots never fire). The model's part goes through the normal one-shot route after the daily provider
     * budget (takeProactiveRequest); health and the screen summary are appended locally (no setting allows
     * sending health data to a model). Delivers a content-free notification; Today shows the card.
     */
    suspend fun maybeWrittenDigest(): Boolean {
        val now = java.time.ZonedDateTime.now(java.time.ZoneId.systemDefault())
        val slot =
            if (hold.held) {
                null
            } else {
                dev.clavent.memory.WrittenDigestSchedule.dueSlot(
                    now,
                    settings.digestMorningTimeOrNull(),
                    settings.digestEveningTimeOrNull(),
                    writtenDigestStore.lastSent(),
                )
            }
        return if (slot == null) {
            false
        } else {
            writeWrittenDigest(now, slot)
        }
    }

    private suspend fun writeWrittenDigest(
        now: java.time.ZonedDateTime,
        slot: dev.clavent.memory.DigestSlot,
    ): Boolean {
        val inputs = digestInputs(now.toLocalDate(), slot, now.zone)
        val labels = digestLabels()
        val result =
            dev.clavent.memory.WrittenDigest.generate(
                inputs,
                labels,
                useModel = true,
            ) { prompt ->
                if (settings.takeProactiveRequest(now.toLocalDate())) {
                    val run = tasks.oneShot(prompt, null, light())
                    run.ok to run.text
                } else {
                    false to ""
                }
            }
        val through = System.currentTimeMillis()
        val local =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val after = writtenDigestStore.latest()?.createdAt ?: now.minusDays(1).toInstant().toEpochMilli()
                dev.clavent.ui.chat.briefLines(
                    dev.clavent.ui.chat.backgroundCards(
                        tasks.runHistory.value,
                        proactiveFeed.cards.value,
                        tasks.tasks.value,
                    ),
                    after,
                    through,
                )
            }
        val entry =
            dev.clavent.memory.WrittenDigestEntry.of(
                now.toLocalDate(),
                slot,
                through,
                listOf(result.text, local).filter(String::isNotBlank).joinToString("\n\n"),
                result.usedModel,
            ).copy(
                sourceTitles = buildList {
                    dev.clavent.memory.WrittenDigest.sections(inputs, labels).forEach { add(it.title) }
                    if (local.isNotBlank()) add(getString(R.string.field_background))
                },
            )
        val written =
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { writtenDigestStore.write(entry) }
            }.isSuccess
        if (written) writtenDigestNotifier.post(slot)
        // Slot and outcome only, never the digest text (rule 6).
        DiagLog.log("digest", "slot=$slot model=${result.usedModel} stored=$written")
        return written
    }

    /** The digest's local data for [date]/[slot]: calendar, due tasks, budget, health, futures, yesterday's note. */
    private suspend fun digestInputs(
        date: java.time.LocalDate,
        slot: dev.clavent.memory.DigestSlot,
        zone: java.time.ZoneId,
    ): dev.clavent.memory.WrittenDigestInputs {
        val calendar =
            runCatching { dev.clavent.ui.home.todayEvents(this, date, zone) }.getOrNull()?.let { events ->
                dev.clavent.ui.home.todayEventRows(events, zone).map { row -> "${row.time} ${row.title}" }
            }
        val dueTasks =
            runCatching { tasks.tasks.value }.getOrDefault(emptyList())
                .filter { it.enabled }
                .mapNotNull { task ->
                    dev.clavent.ui.home.taskFireTime(task, date)?.let { time -> time to task.name }
                }
                .sortedWith(compareBy({ it.first }, { it.second }))
                .map { (time, name) -> "$time $name" }
        val budget =
            runCatching { budgetToday.get() }.getOrNull()?.takeIf { it.known }?.let { pool ->
                getString(
                    R.string.digest_budget_line,
                    dev.clavent.budget.ui.MainMoneyLabels.amount(pool.todayLeft, mainMoneyPrefs.hideAmounts.value),
                )
            }
        val healthDays =
            runCatching {
                if (dev.clavent.health.HealthMetric.entries.any { healthPrefs.tracked(it) }) {
                    dev.clavent.health.HealthToday.read(health, healthPrefs, System.currentTimeMillis(), zone)
                } else {
                    null
                }
            }.getOrNull()
        val health =
            healthDays?.let { days ->
                dev.clavent.ui.home.todayHealthStats(
                    days,
                    System.currentTimeMillis(),
                    zone,
                    resources.configuration.locales[0],
                    digestHealthLabels(),
                ).map { getString(R.string.digest_health_line, it.label, it.value) }
            }
        val screen =
            if (settings.memoryEnabled.value) {
                runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        digest.digests.read(date.minusDays(1))
                    }
                }.getOrNull()?.let { dev.clavent.memory.WrittenDigest.summaryBody(it) }
            } else {
                null
            }
        return dev.clavent.memory.WrittenDigestInputs(
            date = date,
            slot = slot,
            calendar = calendar,
            tasks = dueTasks,
            budget = budget,
            health = health,
            futures = digestFuturesLine(),
            screenSummary = screen,
        )
    }

    /** The futures section: open count and today's paper/real result; null without positions or the futures setup. */
    private suspend fun digestFuturesLine(): String? {
        if (mainMoneyPrefs.hideAmounts.value) return null
        val state =
            try {
                if (!futuresSettings.hasCredentials() && !futuresSettings.scanEnabled.value) return null
                dev.clavent.futures.digestState(
                    futures.store.positions(),
                    futures.client.contextId(),
                    futuresSettings.paperResetAt.value,
                    System.currentTimeMillis(),
                ) ?: return null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return null
            }
        return run {
            val fmt = { v: Double -> String.format(java.util.Locale.ROOT, "%+.2f", v) }
            getString(
                R.string.digest_futures_line,
                state.openPositions.size,
                fmt(state.paperPnlToday),
                fmt(state.realPnlToday),
            )
        }
    }

    private fun digestLabels(): dev.clavent.memory.WrittenDigestLabels =
        dev.clavent.memory.WrittenDigestLabels(
            headingCalendar = getString(R.string.digest_sec_calendar),
            headingTasks = getString(R.string.digest_sec_tasks),
            headingBudget = getString(R.string.digest_sec_budget),
            headingHealth = getString(R.string.digest_sec_health),
            headingFutures = getString(R.string.digest_sec_futures),
            headingScreen = getString(R.string.digest_sec_screen),
            emptyCalendar = getString(R.string.digest_empty_calendar),
            emptyTasks = getString(R.string.digest_empty_tasks),
            modelInstruction = getString(R.string.digest_model_instruction),
        )

    private fun digestHealthLabels(): dev.clavent.ui.home.TodayHealthLabels =
        dev.clavent.ui.home.TodayHealthLabels(
            steps = getString(R.string.health_metric_steps),
            sleep = getString(R.string.health_metric_sleep),
            water = getString(R.string.health_metric_water),
            sleepHm = getString(R.string.today_sleep_hm),
            waterL = getString(R.string.today_water_l),
            waterMl = getString(R.string.today_water_ml),
        )
}

/**
 * One-time legacy migration (ADR-0066 kept the old rootfs on disk): Claude-era skills and commands in it
 * become ordinary DSH skills. Runs in the main process at app start, before the engine starts and before
 * SkillShelf ever scans, and ahead of any future rootfs cleanup; copies only, no new permissions.
 */
private fun ClaventApp.legacyMigration() {
    runCatching {
        dev.clavent.chat.LegacySkillsMigrator(filesDir) { DiagLog.log("legacy-skills", it) }.runOnce()
    }.onFailure { DiagLog.error("legacy-skills", "migration failed", it) }
}

/** How long one check of a futures watch may hold the wake lock (perf/keepalive-idle B); released after each check. */
private const val WATER_SETTLE_MS = 300L

private const val FUTURES_CHECK_MS = 30_000L

/** From the alarm until a watch holds its own lock. */
private const val FUTURES_WAKE_MS = 5_000L
