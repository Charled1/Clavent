package dev.clavent.futures

import android.content.Context.MODE_PRIVATE
import android.net.ConnectivityManager
import android.os.PowerManager
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.engine.CrewStore
import dev.clavent.notify.QuietHours
import dev.clavent.seedBundledSkillLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File

/** How long one check of a futures watch may hold the wake lock (perf/keepalive-idle B); released after each check. */
private const val FUTURES_CHECK_MS = 30_000L

/** From the alarm until a watch holds its own lock. */
private const val FUTURES_WAKE_MS = 5_000L

/** Everything the futures area runs on (ADR-0024/0025): store, settings, the Binance client, the order executor, the strategies and the watches. */
class FuturesDesk(private val app: ClaventApp) {
    val notifier = FuturesNotifier(app) { app.showing }

    /** Whether Binance still accepts the active futures key; the Futures screen shows its alert as a banner. */
    val keyHealth = KeyHealth { activeNetworkId() }

    /** Shared by the settings and the futures stack; built on first use. */
    private val store: SqliteFuturesStore by lazy { SqliteFuturesStore(app) }
    private val contextMutex = Mutex()

    /** The settings (with their prefs/Keystore reads) build lazily on first use, off the startup path. */
    val settings: FuturesSettings by lazy {
        FuturesSettings(app.getSharedPreferences("futures", MODE_PRIVATE), app.secrets, store, contextMutex)
    }

    /** ADR-0079: the one way the agent, the learning loop and an undo change a futures rule. */
    val agentRules: AgentRules by lazy {
        AgentRules(
            settings,
            store,
            System::currentTimeMillis,
            onChanged = { change ->
                runCatching { notifier.ruleChanged(change) }
                    .onFailure { DiagLog.error("futures-notify", "rule change notice failed", it) }
            },
            onUndone = { change -> notifier.clearRuleChange(change) },
            locked = { CrewStore.RISK in CrewStore(app.filesDir).state().locked },
        )
    }

    /**
     * ADR-0080: candles for the agent's strategies. Always from the real market, which needs no key: a strategy is judged on
     * the prices people trade at, whichever account is active.
     */
    private val liveFuturesMarket by lazy {
        BinanceFutures(
            UrlConnectionHttp(),
            { "https://fapi.binance.com" },
            { null },
        )
    }

    /** ADR-0103: the funding virtual trades and strategies are charged is what the exchange really took. */
    val funding by lazy {
        FundingHistory(liveFuturesMarket::fundingRates, System::currentTimeMillis)
    }

    private val strategyHistory: CandleHistory by lazy {
        CandleHistory(liveFuturesMarket::klines, System::currentTimeMillis, funding)
    }

    val strategyLab: StrategyLab by lazy {
        StrategyLab(
            store,
            strategyHistory,
            { settings.rules.value.feeRoundTrip },
            System::currentTimeMillis,
            onStep = { strategy, step ->
                runCatching { notifier.strategyStep(strategy, step) }
                    .onFailure { DiagLog.error("futures-notify", "strategy notice failed", it) }
            },
        )
    }

    val strategyRunner: StrategyRunner by lazy {
        StrategyRunner(
            store,
            strategyLab,
            strategyHistory,
            { settings.rules.value.feeRoundTrip },
            System::currentTimeMillis,
            // A strategy is followed day and night, but nobody answers a proposal in quiet hours.
            onSignal = { strategy, trade -> if (!scanPaused()) proposeSignal(core, strategy, trade) },
        )
    }

    private fun scanPaused(): Boolean =
        core.scanPause.value != null ||
            QuietHours.active(app.getSharedPreferences(QuietHours.PREFS, MODE_PRIVATE))

    val strategyWorkshop: StrategyWorkshop by lazy {
        StrategyWorkshop(
            store = store,
            lab = strategyLab,
            enabled = { settings.scanEnabled.value && !scanPaused() },
            lastRun = { settings.strategyWorkshopAt },
            setLastRun = { settings.strategyWorkshopAt = it },
            clock = System::currentTimeMillis,
            run = { prompt ->
                app.tasks.scanRun(prompt, app.getString(R.string.strategy_workshop_title), StrategyWorkshop.TOOLS)
            },
        )
    }

    /** Looks for a new strategy, asked for on the page or due today; it goes on when the page is left. */
    fun searchStrategy() {
        app.scope.launch { strategyWorkshop.search() }
    }

    private val client =
        BinanceFutures(
            UrlConnectionHttp(),
            { settings.baseUrl },
            { settings.credentials() },
            contextMutex = contextMutex,
            health = keyHealth,
            onKeyAlert = { alert -> runCatching { notifier.keyRejected(alert) } },
        )
    val sync =
        AccountSync(
            client,
            store,
            { settings.rules.value },
            System::currentTimeMillis,
        )

    val core: Futures =
        Futures(
            store = store,
            client = client,
            sync = sync,
            executor =
                OrderExecutor(
                    client,
                    store,
                    { settings.rules.value },
                    { scoped -> sync.sync(scoped) },
                    { symbol -> loadGateInputData(client, symbol, Side.LONG) },
                    app.audit::write,
                    { event ->
                        if (event is OrderEvent.AutomaticEntryPending ||
                            event is OrderEvent.OrderPlaced
                        ) {
                            watchPendingEntries()
                        }
                        if (event is OrderEvent.EmergencyStopped) settings.setScanEnabled(false)
                        runCatching {
                            if (event is OrderEvent.OrderPlaced) {
                                notifyPositionOpened(event.position, event.demo)
                            } else {
                                notifier.order(event)
                            }
                        }
                            .onFailure { DiagLog.error("futures-notify", "order notification failed", it) }
                    },
                    {
                        settings.setAutoEntry(null)
                        settings.setScanEnabled(false)
                    },
                    autonomous = { settings.autoEntryContext.value == it },
                ) { System.currentTimeMillis() },
            rules = { settings.rules.value },
            paperLimit = { settings.paperAnalysisLimit.value },
            onProposal = notifier::proposal,
            clock = System::currentTimeMillis,
            onProposalSettled = notifier::clear,
            paperStart = { settings.paperStart.value.toDouble() },
            paperResetAt = { settings.paperResetAt.value },
            onStopAdvice = notifier::stopAdvice,
            onActionAdvice = notifier::actionAdvice,
        ).apply {
            autoEntryEnabled = { id ->
                settings.autoEntryContext.value == id && settings.scanEnabled.value && !scanPaused()
            }
            scanIntervalMin = { settings.scanIntervalMin.value }
            agentRules = { this@FuturesDesk.agentRules }
            strategyLab = { this@FuturesDesk.strategyLab }
            publicMarket = liveFuturesMarket
            globalMarket = GlobalMarketFeed(UrlConnectionHttp())::current
            val archive = MarketArchive(app.getSharedPreferences("futures_market", MODE_PRIVATE))
            recordMarket = archive::record
            marketHistory = archive::load
            watchlist = { settings.watchlist.value }
            // No title: a vote leaves no chat behind, its reason is kept with the idea.
            askJudge = { prompt -> app.tasks.oneShot(prompt, null).takeIf { it.ok }?.text }
            language = { app.resources.configuration.locales[0].language }
        }

    /** The bundled skills reach the engine's home, then the account is read once. */
    fun start() {
        app.scope.launch(Dispatchers.IO) {
            BUNDLED_SKILLS.forEach(::installSkill)
            seedBundledSkillLibrary(app)
            runCatching { sync.sync() }.onFailure { DiagLog.error("futures-sync", "startup sync failed", it) }
        }
        watchPendingEntries()
    }

    private fun installSkill(name: String) {
        runCatching {
            val text = app.assets.open("dsh-skills/$name/SKILL.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
            SkillInstaller.install(File(app.filesDir, "home"), text, name)
        }.onFailure { DiagLog.error("skill", "$name: install failed", it) }
    }

    private val pendingEntryLock by lazy { futuresLock("limit-entry") }
    private val pendingEntryWatch by lazy {
        futuresWatch(
            pendingEntryLock,
            PendingEntryReceiver.Alarm.ENTRIES,
            3_000L,
            { core.executor.hasPending() },
            { core.executor.checkPending() },
        )
    }
    private val positionLock by lazy { futuresLock("position-plan") }
    private val positionWatch by lazy {
        futuresWatch(
            positionLock,
            PendingEntryReceiver.Alarm.POSITIONS,
            60_000L,
            { core.executor.hasManaged() },
            { core.executor.managePositions() },
        )
    }

    private fun futuresLock(name: String) =
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clavent:$name").apply { setReferenceCounted(false) }

    private fun futuresWatch(
        lock: PowerManager.WakeLock,
        alarm: PendingEntryReceiver.Alarm,
        pauseMs: Long,
        waiting: suspend () -> Boolean,
        check: suspend () -> Unit,
    ) = PendingEntryWatch(
        waiting = waiting,
        check = check,
        armBackup = { PendingEntryReceiver.schedule(app, alarm) },
        cancelBackup = { PendingEntryReceiver.cancel(app, alarm) },
        hold = { lock.acquire(FUTURES_CHECK_MS) },
        release = { if (lock.isHeld) lock.release() },
        pauseMs = pauseMs,
    )

    internal fun notifyPositionOpened(
        position: Position,
        demo: Boolean = false,
    ) {
        val title =
            when {
                position.kind == Kind.PAPER -> R.string.futures_paper_opened
                demo -> R.string.futures_demo_opened
                else -> R.string.futures_real_opened
            }
        val message = app.getString(title, position.symbol, position.side.name)
        app.bubble.positionOpened(message)
        runCatching { notifier.opened(position, message) }
            .onFailure { DiagLog.error("futures-notify", "position notification failed", it) }
    }

    /** Watches waiting limit entries and the open positions that follow a plan, while there are any. */
    fun watchPendingEntries() {
        for (watch in listOf(pendingEntryWatch, positionWatch)) {
            app.scope.launch(Dispatchers.IO) {
                runCatching { watch.run() }.onFailure { DiagLog.error("futures-pending", "watch ended", it) }
            }
        }
    }

    /** The phone may sleep again as soon as the alarm's receiver returns, so it is kept awake until the watches look. */
    internal fun wakeWatches() {
        for (lock in listOf(pendingEntryLock, positionLock)) lock.acquire(FUTURES_WAKE_MS)
        watchPendingEntries()
    }

    /** Android's id for the active network: it changes when the phone moves between Wi-Fi and mobile data or reconnects. */
    private fun activeNetworkId(): String? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.activeNetwork?.networkHandle?.toString()
    }

    private companion object {
        /** Skills that ship with the app and are kept in step with it. */
        val BUNDLED_SKILLS = listOf("vadeli-analiz", "api-servis-tanimi", "spor-kaynagi", "otomasyon-kurucu", "belge-olusturucu")
    }
}
