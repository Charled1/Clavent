package dev.clavent

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.StrictMode
import dev.clavent.approval.wireApprovals
import dev.clavent.assistant.AssistSheetActivity
import dev.clavent.assistant.BankBills
import dev.clavent.assistant.OwnerGate
import dev.clavent.assistant.Suggestion
import dev.clavent.assistant.SuggestionEngine
import dev.clavent.assistant.wireSuggestions
import dev.clavent.automation.AutomationDraft
import dev.clavent.automation.BackgroundHold
import dev.clavent.automation.Origin
import dev.clavent.automation.TaskRunner
import dev.clavent.backup.Arrival
import dev.clavent.budget.BudgetDesk
import dev.clavent.budget.MainMoneyService
import dev.clavent.budget.MoneyHost
import dev.clavent.budget.db.MainMoneyPrefs
import dev.clavent.budget.db.RoomBudgetStore
import dev.clavent.budget.db.RoomMainMoneyData
import dev.clavent.chat.Attachments
import dev.clavent.chat.ChatDraft
import dev.clavent.chat.ChatSession
import dev.clavent.chat.FileOpener
import dev.clavent.chat.ProjectStore
import dev.clavent.chat.QuestionCenter
import dev.clavent.chat.SkillDrafts
import dev.clavent.chatgpt.ChatGptHost
import dev.clavent.checklist.ChecklistDraft
import dev.clavent.checklist.ChecklistDrafts
import dev.clavent.checklist.ChecklistStore
import dev.clavent.country.CountryHost
import dev.clavent.decision.ChainLedger
import dev.clavent.decision.DecisionHub
import dev.clavent.decision.deciderFor
import dev.clavent.diag.DiagLog
import dev.clavent.engine.BrainParts
import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ModelOutcomes
import dev.clavent.engine.ModelRoutes
import dev.clavent.engine.StoppableTaskEngine
import dev.clavent.engine.wireChat
import dev.clavent.engine.wireChatApprovals
import dev.clavent.engine.wireChatEngine
import dev.clavent.engine.wireTaskEngine
import dev.clavent.engine.wireTasks
import dev.clavent.exam.EXAM
import dev.clavent.exam.ExamHost
import dev.clavent.futures.AgentRules
import dev.clavent.futures.FuturesDesk
import dev.clavent.futures.FuturesSettings
import dev.clavent.game.MiniGameActivity
import dev.clavent.github.GithubAccount
import dev.clavent.goals.GoalHost
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthDesk
import dev.clavent.health.HealthPrefs
import dev.clavent.health.HealthRepo
import dev.clavent.invest.FundPlacesPrefs
import dev.clavent.invest.InvestRepo
import dev.clavent.invest.RoomInvestRepo
import dev.clavent.invest.price.BinanceReader
import dev.clavent.invest.price.Http
import dev.clavent.invest.price.PriceUpdater
import dev.clavent.invest.price.TefasReader
import dev.clavent.invest.price.YahooReader
import dev.clavent.keepalive.DashPrefsStore
import dev.clavent.keepalive.TokenStore
import dev.clavent.live.LiveDesk
import dev.clavent.mail.Mailboxes
import dev.clavent.mcp.AgentPerformanceStore
import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.McpSkills
import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.PhoneMcpWait
import dev.clavent.mcp.RemoteMcpStore
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.memory.DailyDigest
import dev.clavent.memory.FileDigestStore
import dev.clavent.memory.GapStore
import dev.clavent.memory.LessonStore
import dev.clavent.memory.NotificationHistory
import dev.clavent.memory.NotificationLog
import dev.clavent.memory.PendingOpen
import dev.clavent.memory.SavedHit
import dev.clavent.memory.SavedSearch
import dev.clavent.memory.ScreenMemory
import dev.clavent.memory.UserMemoryStore
import dev.clavent.memory.VaultMigration
import dev.clavent.memory.VaultStore
import dev.clavent.memory.db.RoomDigestStore
import dev.clavent.memory.db.RoomNotificationHistory
import dev.clavent.memory.db.RoomScreenNotes
import dev.clavent.mind.MindHost
import dev.clavent.navpaths.NavPaths
import dev.clavent.navpaths.RoomNavPathStore
import dev.clavent.notify.NotificationChannels
import dev.clavent.notify.NotificationIntake
import dev.clavent.notify.WrittenDigestDesk
import dev.clavent.opportunity.OppHost
import dev.clavent.owntool.OwnToolService
import dev.clavent.owntool.OwnTools
import dev.clavent.perf.PerfStore
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalGrantsStore
import dev.clavent.policy.DshApprovals
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.policy.WorkModePolicy
import dev.clavent.proactive.HabitDesk
import dev.clavent.proactive.ProactiveBudget
import dev.clavent.proactive.ProactiveEngine
import dev.clavent.proactive.ProactiveFeed
import dev.clavent.proactive.ProactiveGate
import dev.clavent.proactive.ProactiveWire
import dev.clavent.quick.Bubble
import dev.clavent.quick.QuickChatActivity
import dev.clavent.quick.ReplyNotifier
import dev.clavent.quick.WorkingNotifier
import dev.clavent.quick.workingLine
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.settings.AppSettings
import dev.clavent.settings.DshProviders
import dev.clavent.settings.SecretStore
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.siteapi.SiteProbeService
import dev.clavent.social.SocialHost
import dev.clavent.sports.SportsHub
import dev.clavent.sports.wireSports
import dev.clavent.startup.AppIdentity
import dev.clavent.startup.Databases
import dev.clavent.startup.DebugStrictMode
import dev.clavent.startup.EngineWarmUpSequencer
import dev.clavent.startup.runDebugProbe
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.notify.NotificationHosts
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.tools.otp.OtpOffer
import dev.clavent.tools.screen.AgentScreen
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStore
import dev.clavent.ui.JobSteps
import dev.clavent.ui.settings.SkillDraftHandoff
import dev.clavent.ui.theme.Looks
import dev.clavent.unlock.RelockWatcher
import dev.clavent.unlock.ScreenUnlocker
import dev.clavent.unlock.UnlockOutcome
import dev.clavent.unlock.isAgentCall
import dev.clavent.unlock.startScreenUnlock
import dev.clavent.update.createUpdateController
import dev.clavent.update.createUpdateWatch
import dev.clavent.update.watchUpdates
import dev.clavent.usage.UsageStore
import dev.clavent.voice.PiperVoice
import dev.clavent.voice.VoiceController
import dev.clavent.voice.WakeWordService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

open class ClaventApp : Application() {
    internal val embeddingCache = dev.clavent.memory.EmbeddingCache()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            embeddingCache.release()
            dev.clavent.siteapi.AndroidSiteApi.releaseRows()
        }
    }

    lateinit var approvals: ApprovalCenter
        private set

    /** The agent's ask_user_question cards in the chat. */
    val questions = QuestionCenter()
    lateinit var chat: ChatSession

    /** What the chats run on: Clavent's own brain. */
    lateinit var dshEngine: DshEngine

    /** On-device audit log of engine approval decisions. */
    lateinit var audit: dev.clavent.policy.AuditLog
        private set

    /** The chat engine's approval decider; its audit failure count shows in Diagnostics. */
    lateinit var dshApprovals: DshApprovals
        private set

    /** Failed audit writes of the chat decider (0 until startup wires it). */
    val auditFailureCount: Int get() = if (::dshApprovals.isInitialized) dshApprovals.auditFailureCount else 0
    lateinit var attachments: Attachments
        private set
    val fileOpener by lazy { FileOpener(this) }
    lateinit var bubble: Bubble
        private set
    lateinit var settings: AppSettings
    lateinit var secrets: SecretStore
        private set

    /** Opens the lock screen with the saved PIN for a live chat turn or task (ADR-0042). */
    lateinit var unlocker: ScreenUnlocker
        private set

    /** ADR-0053: armed when the assistant sheet opens on the lock screen; personal calls then wait for the owner. */
    val ownerGate by lazy {
        OwnerGate(
            locked = { getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true },
            prompt = {
                startActivity(
                    Intent(this, AssistSheetActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(AssistSheetActivity.EXTRA_OWNER, true),
                )
            },
        )
    }

    lateinit var dshProviders: DshProviders
        private set

    /** The last dsh turn or connection test per route, for the Settings status (OpenCode audit P0.5). */
    val modelOutcomes = ModelOutcomes()

    /** The decision model (ADR-0037): screen filter, screen state, described taps, chat-only turns. */
    lateinit var decisions: DecisionHub
        private set

    /** Right and wrong touches of the second screen's chain; it switches itself off past its bar. */
    lateinit var chainLedger: ChainLedger
        private set

    /** Saved routes (İş 4b, ADR-0038). The store opens lazily: memoryDb is created later in onCreate. */
    lateinit var navPaths: NavPaths
        private set

    lateinit var traces: TraceRecorder
        private set
    lateinit var voice: VoiceController
        private set

    /** ADR-0055: how many of Clavent's own voice screens (sheet, voice mode) are on screen; the wake word pauses then. */
    val voiceSurfaces = MutableStateFlow(0)

    /** ADR-0052: the downloadable Piper reading voice. */
    private val localVoice = lazy { PiperVoice(filesDir, scope) { settings.readVoice.value } }
    val piperVoice by localVoice
    lateinit var tasks: TaskRunner
        private set

    /** Tasarım 5 · Ayarlar "Duraklat": tasks, triggers and proactive cards wait until Sürdür; the chat keeps working. */
    val hold by lazy {
        val p = getSharedPreferences("settings", MODE_PRIVATE)
        BackgroundHold(
            load = { p.getLong("holdSince", 0L).takeIf { it > 0L } },
            save = { v -> p.edit().putLong("holdSince", v ?: 0L).apply() },
        )
    }

    /** Tasarım 5 · projects: names plus a shared folder under the engine's home. */
    val projects by lazy { ProjectStore(File(filesDir, "projects.json"), File(filesDir, "home")) }

    lateinit var screenWorkActive: StateFlow<Boolean>
        private set

    lateinit var agentScreen: AgentScreen
        private set
    lateinit var memory: ScreenMemory
        private set
    lateinit var digest: DailyDigest
        private set

    /** A task the automation screen opens in its editor once (the morning briefing card). */
    val automationDraft = AutomationDraft()
    val checklistDraft = ChecklistDraft()

    /** D.15: the list a Memory search hit opens on the lists screen. */
    val listOpen = PendingOpen()
    val memoryItemOpen = PendingOpen()

    /** The gap a chat notice points at (ADR-0108). */
    val gapOpen = PendingOpen()
    val chatDraft = ChatDraft()

    lateinit var checklists: ChecklistStore
        private set

    /** A chat that only waits for its user's word keeps nobody else from working (ADR-0152). */
    fun chatWorks(): Boolean = chat.busy.value && questions.pending.value.isEmpty() && approvals.pending.value.none { it.patient }

    /** E2: the chat an agent's task_create / task_run binds to right now ([Origin]). */
    fun chatTaskOrigin(): String? = Origin.of(chat.busy.value, chat.currentSession(), tasks.running.value != null)

    /**
     * D.15 "Search saved": memory, lists, screen memory and daily summaries. Blocking (encrypted stores and Room); call
     * off the main thread. An unreadable list store is skipped, never fatal.
     */
    fun savedSearch(
        query: String,
        limit: Int,
    ): List<SavedHit> =
        SavedSearch.search(
            query,
            memories = userMemory.all(),
            lists = runCatching { checklists.all() }.getOrDefault(emptyList()),
            screens = { q, n -> memory.store.search(q, limit = n) },
            summaries = { q, n -> digest.digests.search(q, limit = n) },
            limit = limit,
        )

    lateinit var checklistDrafts: ChecklistDrafts
        private set

    /** Explicit facts/preferences in Keystore-backed storage, separate from screen-history notes. */
    lateinit var userMemory: UserMemoryStore
        private set

    /** What the agent learned from its failures; the engine writes the book (ADR-0083). */
    val lessons by lazy { LessonStore(File(filesDir, "dsh-home/android")) }

    /** What the agent could not do, kept by the engine (ADR-0108). */
    val gaps by lazy { GapStore(File(filesDir, "dsh-home/android")) }

    /** The tools the agent wrote for itself, their runner and the user's decisions (ADR-0109). */
    val ownTools by lazy { OwnTools(this) }

    /** How the agent's work really went; the engines write the record (ADR-0084). */
    val agentPerformance by lazy { AgentPerformanceStore(File(filesDir, "dsh-home/android")) }
    lateinit var remoteMcp: RemoteMcpStore
        private set

    /** The MCP and skills page (İş 5). */
    lateinit var mcpSkills: McpSkills
        private set
    lateinit var suggestions: SuggestionEngine
        private set

    /** İş 6: the Proactive feed (screen and settings read it) and the engine that fills it. */
    lateinit var proactiveFeed: ProactiveFeed
        private set

    /** ADR-0100: Proaktif's second mind. */
    lateinit var mind: MindHost
        private set
    lateinit var proactive: ProactiveEngine
        private set

    /** The Proactive gate; also judges bill-looking notifications from non-bank sources (spec §5.5). */
    internal val proactiveGate by lazy {
        // E6: a disabled decision model costs nothing; past today's cap the gate answers from on-device rules.
        val ask =
            ProactiveBudget.guard({
                settings.decision.value.enabled && settings.takeProactiveRequest()
            }, decisions::proactive)
        ProactiveGate(ask = ask, label = { pkg -> pkg?.let { installedApps.label(it) } })
    }
    lateinit var notificationLog: NotificationHistory
        private set

    /** Per-turn usage meter (M-8, PLAN §12): shown in Settings, kept two weeks, never leaves the phone. */
    lateinit var usage: UsageStore
        private set

    lateinit var budgetStore: RoomBudgetStore
        private set

    /** The health area (ADR-0045, ADR-0099, ADR-0113). */
    lateinit var healthDesk: HealthDesk
        private set
    val health: HealthRepo get() = healthDesk.repo
    val healthPrefs: HealthPrefs get() = healthDesk.prefs
    val healthBook: HealthBook get() = healthDesk.book

    /** The sports area (ADR-0046): settings, sources, the cached board. */
    lateinit var sports: SportsHub
        private set

    /** The portfolio (spec 2026-11-26 investment core), in the same budget.db. */
    lateinit var invest: InvestRepo
        private set

    /** The main balance and saving goals (user decisions 2026-12-06): anchor and the hide switch in prefs, goals in budget.db. */
    lateinit var mainMoneyPrefs: MainMoneyPrefs
        private set

    /** Gece tasarımı B: which lines the status notification shows (Settings › Notifications). */
    val dashPrefs by lazy { DashPrefsStore(this) }

    lateinit var mainMoney: MainMoneyService
        private set

    val priceUpdater by lazy {
        val http = Http.default
        PriceUpdater(
            invest,
            listOf(
                YahooReader(http),
                BinanceReader(http),
                TefasReader(http),
            ),
        )
    }
    val investNotes by lazy { dev.clavent.invest.investNotes(this) }

    /** The technical settings the agents look after (ADR-0131). */
    val areaDesk by lazy { dev.clavent.crew.AreaDesk(this) }

    /** What the widget, the cards and the limit warnings read. */
    val budgetDesk by lazy { BudgetDesk(this) }

    /** Plans the agent drafted; only the user's tap on the card puts one into force. */
    val budgetDrafts by lazy {
        dev.clavent.budget.BudgetDrafts(
            File(filesDir, "budget/drafts.json"),
            budgetStore,
            mainMoneyPrefs,
            { budgetStore.read(it) },
            waiting = { money.waiting },
            changed = { budgetDesk.changed() },
        )
    }

    /** Goals over weeks (ADR-0106). */
    val goals: GoalHost by lazy { GoalHost(this) }

    /** The opportunity corner (ADR-0112). */
    val opportunity: OppHost by lazy { OppHost(this) }

    /** The mailboxes the agent may read (ADR-0116). */
    val mail: Mailboxes by lazy { Mailboxes(secrets) }

    /** ADR-0155: where a key from the card in the chat goes. */
    internal val keys by lazy { dev.clavent.keys.AppKeys(this) }

    /** The GitHub sign-in (ADR-0129). */
    val github: GithubAccount by lazy { GithubAccount(secrets) }

    /** The paired computer (ADR-0149). */
    val pc: dev.clavent.pc.PcHost by lazy { dev.clavent.pc.PcHost(this) }

    /** Posts and the accounts they go to; nothing leaves without the user's word for that account. */
    val social by lazy { SocialHost(this) }

    internal val brain by lazy { BrainParts(this) }

    /** The user's own ChatGPT plan as a model service (a preview at OpenAI). */
    internal val chatGpt by lazy { ChatGptHost(this) }

    /** The agent's exam (ADR-0115). */
    val exam: ExamHost by lazy { ExamHost(this) }

    /** Where the user lives, and what is known of it. */
    val country: CountryHost by lazy { CountryHost(this) }

    /** The pay cycle, the fund and the bank inbox (ADR-0101). */
    val money: MoneyHost by lazy { MoneyHost(this) { title, text, id -> budgetDesk.notifier.post(title, text, id) } }

    /** Futures core, settings and tools (ADR-0024/0025). */
    lateinit var futuresDesk: FuturesDesk
        private set
    val futures: dev.clavent.futures.Futures get() = futuresDesk.core
    val futuresSettings: FuturesSettings get() = futuresDesk.settings

    /** ADR-0079: the one way the agent, the learning loop and an undo change a futures rule. */
    val agentRules: AgentRules get() = futuresDesk.agentRules

    /** The old Obsidian notes: moved once, then kept in step with retention and deletes (ADR-0035). */
    val vault: VaultMigration by lazy { vaultMigration(processStartedAt) }
    private val processStartedAt = Instant.now()

    private fun vaultMigration(startedAt: Instant): VaultMigration {
        val screenDir = File(settings.memoryDir.value)
        val notesDir = NotificationLog.dirFor(settings.memoryDir.value)
        val digestDir = File(screenDir, DailyDigest.FOLDER)
        return VaultMigration(
            legacyScreen = VaultStore({ screenDir }),
            legacyNotifications = NotificationLog({ notesDir }),
            legacyDigests = FileDigestStore { digestDir },
            legacyDirs = listOf(screenDir, notesDir),
            screen = memory.store,
            notifications = notificationLog,
            digests = digest.digests,
            markerFile = File(File(filesDir, "memory"), "migrated-from-vault"),
            startedAt = { startedAt },
        )
    }

    /** H2: Ask clears every override; Autonomous enables only AutoPolicy-covered tools. */
    fun setWorkMode(mode: WorkMode) {
        settings.setWorkMode(mode)
        if (!WorkModePolicy.enter(mode, approvals.fullActive.value)) approvals.setFull(false)
    }

    internal lateinit var bankBills: BankBills
    internal lateinit var installedApps: InstalledApps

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

    /** Which model does what. */
    val routes by lazy { ModelRoutes(this) }

    /** The alarm's receiver: nothing is watched while the app is in recovery. */
    internal fun wakeFuturesWatches() {
        if (::futuresDesk.isInitialized) futuresDesk.wakeWatches()
    }

    override fun onCreate() {
        super.onCreate()
        // Cold start (perf report #3): in debug builds only, log any disk/network work that still
        // happens on the main thread during startup, so moving it off main stays measurable in logcat.
        // Release builds never install a policy.
        DebugStrictMode.install(BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
        }
        AppIdentity.init(this)
        // Shizuku's user-service args must be configured before anything can call exec()/service():
        // the shell now fails loudly instead of caching an empty ComponentName. Harmless in the
        // app's other processes (it only stores BuildConfig strings; no binder is touched here).
        ShizukuShell.configure(
            BuildConfig.APPLICATION_ID,
            BuildConfig.DEBUG,
            BuildConfig.VERSION_CODE,
        )
        // ADR-0063: self-ADB fallback link (only when Shizuku is not ready); no key material touched.
        SelfAdbLink.configure(this)
        // The process that loads one public page for the site API (ADR-0102) has none of the app's services, stores or UI state.
        if (getProcessName().endsWith(":" + SiteProbeService.PROCESS)) return
        // And for the one that runs a tool the agent wrote (ADR-0109): no key, store or service of the app exists there.
        if (getProcessName().endsWith(":" + OwnToolService.PROCESS)) return
        // And for a mini game, which only draws.
        if (getProcessName().endsWith(":" + MiniGameActivity.PROCESS)) return
        // E3: every user-facing channel exists from the start, so Settings › Notifications can open each one.
        runCatching { NotificationChannels.ensure(this) }.onFailure { DiagLog.error("notify", "channels", it) }
        // The bubble's status labels resolve through resources (D1).
        val named = InstalledApps(this)
        AgentStatus.init(named::label) { res, args -> getString(res, *args) }
        ModelDiscovery.init(BuildConfig.VERSION_NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            DiagLog.error("crash", "Uncaught on ${thread.name}", e)
            previous?.uncaughtException(thread, e)
        }
        settings = AppSettings(this)
        // Records just brought over from today's Clavent: that one still does its jobs, so here everything waits for a word.
        Arrival.settle(filesDir) {
            hold.hold()
            settings.setFuturesOpen(false)
        }
        Looks.now = settings.look.value
        country.start()
        // The privileged-shell backend the user picked (Phone control); PrivilegedShells reads it live.
        dev.clavent.selfadb.PrivilegedShells.configure { settings.privilegedBackend.value }
        approvals = wireApprovals(this)
        secrets = SecretStore(this)
        userMemory = UserMemoryStore(secrets)
        remoteMcp = RemoteMcpStore(filesDir)
        checklists = ChecklistStore(secrets)
        checklistDrafts = ChecklistDrafts(secrets)
        dshProviders = DshProviders(this, secrets)
        decisions =
            DecisionHub(
                { settings.decision.value },
                { deciderFor(settings.decision.value, secrets, dshProviders.catalog().definitions()) },
                appLabel = InstalledApps(this)::label,
                onUnreachable = { reason -> settings.turnDecisionOff(reason) },
            )
        chainLedger =
            ChainLedger(getSharedPreferences("zincir", MODE_PRIVATE)) { settings.setDecision(settings.decision.value.copy(chain = false)) }
        val navStore = RoomNavPathStore { databases.memory.navPaths() }
        navPaths =
            NavPaths(
                { navStore },
                { settings.decision.value },
                InstalledApps(this)::label,
                versionOf = { pkg -> runCatching { packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrNull() },
            )
        traces = TraceRecorder(TraceStore(File(filesDir, "traces")))
        voice = VoiceController(this)
        voice.piper = { replySpeaker() }
        voice.piperFailed = { piperVoice.markFailed() }
        voice.piperRelease = { if (localVoice.isInitialized()) piperVoice.release() }
        voice.piperPreload = { piperVoice.preload() }
        WakeWordService.sync(this)
        audit = dev.clavent.policy.AuditLog(File(filesDir, "logs/audit.log"))
        // ADR-0063: the self-ADB grant audits through this shared instance, never a second AuditLog.
        SelfAdbLink.configure(this, audit::write)
        futuresDesk = FuturesDesk(this).also { it.start() }
        dshApprovals = wireChatApprovals(this)
        dshEngine = wireChatEngine(this)
        usage = UsageStore(File(filesDir, "usage.json"))
        chat = wireChat(this)
        mcpSkills =
            McpSkills(
                remoteMcp,
                RemoteMcpTokens(secrets),
                dev.clavent.chat.SkillShelf(filesDir),
                busy = { chat.anyBusy.value },
                restart = { chat.reload() },
                skillDrafts = SkillDrafts(filesDir),
            )
        scope.launch { chat.current.collect { approvals.quiet.clear() } }
        attachments = Attachments(this)
        bubble = Bubble(this, chat, approvals, onScreenTurn = { agentScreen.userScreenTurn = true })
        // Task-originated phone-mcp decisions go to the same on-device audit log.
        TaskCalls.shared.audit = audit::write
        // ADR-0064: scoped-grant create/use/revoke/expire lines go to the same audit log.
        ApprovalGrantsStore.shared(this).audit = audit::write
        val taskEngine = wireTaskEngine(this).also { taskEngineForStop = it }
        tasks = wireTasks(this, taskEngine)
        agentScreen = AgentScreen(this)
        screenWorkActive =
            combine(
                chat.anyBusy,
                tasks.running,
                TaskCalls.shared.taskRunningFlow,
            ) { busy, taskId, taskRunning -> busy || taskId != null || taskRunning }
                .stateIn(scope, SharingStarted.Eagerly, false)
        PhoneAccessibilityService.targetDisplay = agentScreen::target
        val installed = InstalledApps(this)
        // Cold start (perf report #3): databases deferred below; the IO pre-open keeps the recovery screen reachable.
        memory =
            ScreenMemory(
                this, dev.clavent.memory.RecallScreens(RoomScreenNotes({ databases.memory }), userMemory),
                enabled = { settings.memoryEnabled.value }, pausedUntil = { settings.memoryPausedUntil.value },
                excluded = { settings.memoryExcluded.value }, label = installed::label,
            )
        PhoneAccessibilityService.onUserScreenEvent = memory::onEvent
        PhoneAccessibilityService.screenActiveFlow = AgentStatus.screenActive
        PhoneAccessibilityService.demonstration = navPaths.demonstration
        PhoneAccessibilityService.onUserInput = { RelockWatcher.shared.userInput() }
        dev.clavent.tools.screen.agentActionHook = { RelockWatcher.shared.agentAction() }
        digest =
            DailyDigest(
                memory.store,
                dev.clavent.memory.RecallDigests(RoomDigestStore({ databases.memory }), userMemory),
                ask = { prompt, date ->
                    val day = date.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))
                    tasks.oneShot(prompt, getString(R.string.digest_chat_title, day), light()).let { it.ok to it.text }
                },
            )
        installedApps = installed
        notificationLog = RoomNotificationHistory({ databases.memory })
        scope.launch(Dispatchers.IO) { databases.preOpen() }
        scope.launch(Dispatchers.IO) { runCatching { ownTools.offerSeeds() }.onFailure { DiagLog.error("own-tools", "offer", it) } }
        budgetStore = RoomBudgetStore({ databases.budget })
        invest =
            RoomInvestRepo(
                { databases.budget },
                FundPlacesPrefs(this),
                pocket = { money.book.doc().fund?.code },
                pocketChanges = { money.book.state },
            )
        mainMoneyPrefs = MainMoneyPrefs(this)
        mainMoney =
            MainMoneyService(
                RoomMainMoneyData({ databases.budget }, mainMoneyPrefs) { invest },
                onChange = { budgetDesk.changed() },
                pocket = { runCatching { money.book.plan(LocalDate.now()).pocket }.getOrDefault(0) },
            )
        healthDesk = HealthDesk(this).also { it.start() }
        social.start(scope)
        sports = wireSports(this)
        scope.launch(Dispatchers.IO) {
            runCatching { budgetDesk.notifier.check() }.onFailure { DiagLog.error("Budget", "limit check", it) }
        }
        bankBills = BankBills(settings::bankBills, settings::setBankBills)
        suggestions = wireSuggestions(this)
        // G2/A1: the :tools PhoneNotificationListener records and learns through this host.
        NotificationHosts.current = notifications
        // The old Obsidian notes move into Room once (ADR-0035); then the last day of notifications comes back, so cards
        // survive a restart (not re-emitted: no automation runs).
        scope.launch(Dispatchers.IO) {
            runCatching { vault.run() }.onFailure { DiagLog.error("memory", "vault migration", it) }
            runCatching { NotificationStore.shared.restore(notificationLog.recent(Instant.now())) }
                .onFailure { DiagLog.error("notif-log", "restore", it) }
            suggestions.refresh()
        }
        runCatching { ShizukuShell.init() }.onFailure { DiagLog.error("shizuku", "init", it) }
        OtpOffer.start(
            this,
            scope,
            NotificationStore.shared,
        ) { settings.otpOffer.value }
        // An app muted on the background screen when the previous process died gets its audio back once Shizuku is up (8.1).
        scope.launch(Dispatchers.IO) {
            ShizukuShell.state.first { it == ShizukuState.READY }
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
        scope.launch { chat.replies.collect { if (resumed <= 0 && !liveTalk) replyNotifier.post(it) } }
        startWorkingNotice()
        scope.launch(Dispatchers.IO) { watchUpdates(updateWatch) }
        unlocker = startScreenUnlock(this)
        if (BuildConfig.DEBUG) runDebugProbe(this)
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    DiagLog.error("agentscreen", "turn end policy failed", e)
                    false
                }
            }
        }
        ProactiveWire(this).run {
            proactiveFeed = feed
            mind = mindHost
            proactive = engine
            start()
        }
    }

    /** The running task engine, for the user's Stop (D.14). */
    internal val jobSteps = JobSteps()

    internal fun stopTask(id: String) {
        taskEngineForStop?.stop(id, getString(R.string.chat_stopped))
    }

    internal fun stopBackgroundJob() {
        // Or the exam would ask the same job once more.
        if (tasks.running.value?.startsWith(EXAM) == true) exam.stop()
        taskEngineForStop?.stopAll(getString(R.string.chat_stopped))
    }

    private var taskEngineForStop: StoppableTaskEngine? = null

    /** What the app looks like, from the next frame on. */
    fun setLook(look: AppSettings.Look) {
        settings.setLook(look)
        Looks.now = look
    }

    /** Stop in a chat: this turn, or everything while Clavent is held by Pause. */
    fun stopTurn() = if (PauseGate.shared.paused.value) stopEverything() else chat.stop()

    /**
     * The user's Stop from the working notification, or a pause that ran out (D.14): held calls are released as
     * stopped, every working chat and background job stops, tasks waiting their turn are taken off the queue (or the
     * next one would start right away) and every running task ends.
     */
    fun stopEverything() {
        LiveDesk.stop()
        PauseGate.shared.stop()
        exam.stop()
        chat.stopAll()
        // An unreadable queue must not keep the running task from stopping.
        runCatching { tasks.cancelQueued() }.onFailure { DiagLog.error("stop", "queued runs not cancelled", it) }
        taskEngineForStop?.stopAll(getString(R.string.chat_stopped))
    }

    /** Called by the policy engine when a screen tool meets the lock screen; only agent calls may unlock (ADR-0042). */
    suspend fun unlockForAgent(): Boolean =
        ownerGate.mayAutoUnlock() &&
            isAgentCall(currentCoroutineContext()) &&
            unlocker.unlock() == UnlockOutcome.UNLOCKED

    /** One for the whole app: what the watch found or downloaded is what About shows. */
    internal val updates by lazy { createUpdateController(this, approvals) }
    internal val updateWatch by lazy { createUpdateWatch(this, updates) }

    private fun screenInUse(): Boolean =
        screenWorkActive.value || chat.runs.value.any { it.busy.value } || tasks.running.value != null ||
            TaskCalls.shared.taskRunningFlow.value

    private fun startWorkingNotice() {
        PauseGate.shared.onExpire = { scope.launch { stopEverything() } }
        val notifier = WorkingNotifier(this)
        scope.launch {
            combine(
                chat.anyBusy,
                AgentStatus.status,
                chat.steps,
                approvals.pending,
                PauseGate.shared.paused,
            ) { busy, status, steps, pending, paused ->
                workingLine(busy, status, steps, waiting = pending.isNotEmpty(), paused = paused)
            }.distinctUntilChanged().collect { line -> if (line == null) notifier.cancel() else notifier.show(line) }
        }
    }

    private val replyNotifier by lazy { ReplyNotifier(this) }

    private fun ownsChat(activity: Activity) = activity is MainActivity || activity is QuickChatActivity

    /** The widget's top suggestion; null before the engine exists or has published. */
    fun currentTopSuggestion(): Suggestion? = if (::suggestions.isInitialized) suggestions.suggestions.value.firstOrNull() else null

    /** What the notification listener hands over. */
    val notifications by lazy { NotificationIntake(this, processStartedAt.toEpochMilli()) }

    fun refreshSuggestions() {
        if (::suggestions.isInitialized) suggestions.refresh()
    }

    /** A line Proaktif may say, under its own switches and daily limit; false before it exists. */
    internal fun tell(
        key: String,
        text: String,
        open: String,
    ): Boolean = ::mind.isInitialized && mind.tell(key, text, open)

    val habits by lazy { HabitDesk(this) }
    val writtenDigest by lazy { WrittenDigestDesk(this) }

    /** The Room databases; their files open in the background. */
    val databases by lazy { Databases(this) }

    /** Set when a database cannot open; the recovery screen stands in for the app. */
    val startupFailure get() = databases.failure

    /** The draft a chat notice asks the MCP and skills page to preview on its next opening (consumed once). */
    val skillDraftOpen = SkillDraftHandoff()

    /**
     * Engine warm-up sequencing (perf report #4): on the first frame, wait (on IO) for the phone-mcp
     * server to be bound and verified, then warm the engine. KeepAliveService starts the server from
     * MainActivity.onCreate, so by the first frame it is normally already bound; the wait uses the
     * same attempt budget as the engine launch's own probe, and a server that never verifies still
     * warms up (the launch probe then falls back exactly as before).
     */
    private val engineWarmUpSequencer =
        EngineWarmUpSequencer(
            scope,
            awaitPhoneMcpBound = {
                val token = TokenStore.get(this@ClaventApp)
                val portFile = File(filesDir, PhoneMcpEndpoint.FILE_NAME)
                runCatching {
                    PhoneMcpWait.awaitVerifiedAsync(
                        readPort = { PhoneMcpEndpoint.readPort(portFile) },
                        probe = { port -> PhoneMcpEndpoint.probe(port, token) },
                    ) != null
                }.getOrDefault(false)
            },
            warmUp = { if (::chat.isInitialized) chat.warmUp() },
            startupFailed = { startupFailure.value != null },
        )

    /** Called by MainActivity once the first frame is posted: warms the engine behind the phone-mcp bind. */
    fun warmUpEngineAfterFirstFrame() = engineWarmUpSequencer.onFirstFrame()

    /** What the user calls the task [id]; the app's own small jobs share one name. */
    fun taskName(id: String): String =
        when {
            id == "futures-scan" -> getString(R.string.futures_scan_title)
            id.startsWith(EXAM) -> getString(R.string.exam_run_name)
            else ->
                tasks.runHistory.value.firstOrNull { (it.request.chainId ?: it.request.id) == id }?.request?.name
                    ?: tasks.tasks.value.firstOrNull { it.id == id }?.name
        }?.takeIf(String::isNotBlank) ?: getString(R.string.trace_small)

    /** The Hafif (light) route, falling back to Ana; the small internal one-shot jobs run on it. */
    fun light(): DshRoute = routes.light()

    /** ADR-0070: the performance-baseline store; first access also wires the tool-latency sink. */
    val perf: PerfStore by lazy {
        PerfStore(File(filesDir, "perf-baseline.json")).also { store ->
            McpHandler.latencyRecorder = { name, ms -> store.addToolLatency(name, ms) }
        }
    }
}
