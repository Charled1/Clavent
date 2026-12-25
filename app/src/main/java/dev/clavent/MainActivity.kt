package dev.clavent

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import dev.clavent.keepalive.KeepAliveService
import dev.clavent.settings.AppSettings
import dev.clavent.tools.apps.OpenScreens
import dev.clavent.ui.AutomationScreen
import dev.clavent.ui.ChatScreen
import dev.clavent.ui.DiagnosticsScreen
import dev.clavent.ui.SettingsScreen
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.applyBackKey
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import dev.clavent.proactive.R as PR

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        dev.clavent.perf.PerfColdStart.markStart()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val app = application as ClaventApp
        if (app.startupFailure.value == null) KeepAliveService.start(this)
        // UX bulgusu 4: a cold start from the approval notification — if its card is already gone (process
        // death), say so in the chat instead of silently reopening the previous screen.
        if (savedInstanceState == null) {
            handleApprovalLink(intent, app)
            handleHealthLink(intent, app)
        }
        // No automatic Ubuntu install: embedded dsh is the fresh-install and only selectable main engine.
        // Launcher shortcut "Yeni sohbet": only on a fresh start, not when the activity is recreated.
        // G0/S3 residual: the public shortcut action itself cannot be authenticated (XML shortcuts
        // carry no extras); its worst effect is opening a fresh chat while history stays in the drawer.
        val req = resolveLaunchRequest(intent, freshLaunch = savedInstanceState == null)
        if (req.newChat && app.startupFailure.value == null) app.chat.newChat(prewarm = false)
        if (savedInstanceState == null && intent.action == Intent.ACTION_MAIN && app.startupFailure.value == null) {
            when (launchTargetFor(app.settings.launchScreen.value)) {
                LaunchTarget.PERSONAL_AGENT -> app.chat.openMain(prewarm = false)
                LaunchTarget.HOME -> app.chat.newChat(prewarm = false)
            }
        }
        // Deep links (`clavent://open/<screen>`) only navigate: LaunchNav applies the same strict
        // allowlist on this cold path and in `onNewIntent`; query, fragment and extras never act.
        budgetTab.value = req.budgetTab
        proposalId.value = req.proposalId
        strategyId.value = req.strategyId
        val showWizard =
            app.startupFailure.value == null && savedInstanceState == null &&
                decideSetupWizard(app, externalRequest = req.destination != null)
        // Draw edge to edge and handle insets in Compose: with targetSdk 28 adjustResize alone does not always keep the
        // composer above the keyboard.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val showSplash = splashToday(app, coldStart = savedInstanceState == null)

        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                val failure = app.startupFailure.collectAsState().value
                if (failure != null) {
                    dev.clavent.ui.startupRecoveryScreen(failure)
                }
                if (failure == null) {
                    var shown by rememberSaveable { mutableStateOf(launchDestination(req.destination, showWizard)) }
                    androidx.compose.runtime.SideEffect { chatVisible = shown == Destination.CHAT }
                    // A screen opened from Settings returns there; every other one returns to chat, and diagnostics always to Settings.
                    var fromSettings by rememberSaveable { mutableStateOf(false) }
                    val parent =
                        when (shown) {
                            Destination.CHAT -> null
                            Destination.DIAGNOSTICS -> Destination.SETTINGS
                            else -> if (fromSettings) Destination.SETTINGS else Destination.CHAT
                        }
                    androidx.compose.runtime.LaunchedEffect(shown) {
                        if (shown != Destination.SETTINGS && shown !in SETTINGS_SCREENS) fromSettings = false
                    }
                    val leave = {
                        shown = parent ?: Destination.CHAT
                        fromSettings = false
                    }
                    val exitSetup = {
                        app.settings.setSetupWizardDone(true)
                        shown = Destination.CHAT
                    }
                    val settingsNav =
                        androidx.compose.runtime.remember { SettingsNav.deepLinked(intent.dataString) }
                    val settingsBack = { settingsNav.applyBackKey(Destination.CHAT) { shown = it } }
                    WarmNavEffect(
                        warmNavRequest.value,
                        settingsNav,
                        WarmActions(
                            { app.chat.newChat() },
                            { shown = it },
                            { budgetTab.value = it },
                            { proposalId.value = it },
                            { strategyId.value = it },
                        ),
                    )
                    BackHandler(enabled = parent != null) {
                        when (shown) {
                            Destination.SETUP -> exitSetup()
                            Destination.SETTINGS -> settingsBack()
                            else -> leave()
                        }
                    }
                    val settingsPage = settingsNav.current
                    androidx.compose.runtime.SideEffect { OnScreen.place = NavPlace(shown, settingsPage) }
                    val states = rememberSaveableStateHolder()
                    // Surface, not a bare Box: it sets the default text colour that Scaffold used to provide.
                    androidx.compose.material3.Surface(
                        Modifier.fillMaxSize().page()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                            .navigationBarsPadding().imePadding(),
                        color = pageGround,
                        contentColor = Cp.colors.labelPrimary,
                    ) {
                        // Each destination keeps its own saved state (draft, scroll position, open sections) while another is shown.
                        val base = if (shown == Destination.AUTOMATION) Destination.CHAT else shown
                        if (shown == Destination.AUTOMATION) {
                            AutomationScreen(app, onBack = leave)
                        }
                        val openPage = { page: dev.clavent.ui.settings.SettingsPage ->
                            settingsNav.open(page, from = shown)
                            shown = Destination.SETTINGS
                        }
                        Crossfade(base, animationSpec = Motion.fade(Motion.FAST), label = "destination") { d ->
                            states.SaveableStateProvider(d.name) {
                                androidx.compose.runtime.CompositionLocalProvider(dev.clavent.ui.settings.LocalOpenSettingsPage provides openPage) {
                                    when (d) {
                                        // Bugün has no page of its own: its links arrive as the home page (LaunchNav).
                                        Destination.CHAT, Destination.TODAY ->
                                            ChatScreen(app, onNavigate = {
                                                // The settings' own row opens their home, whatever stood open last.
                                                if (it == Destination.SETTINGS) settingsNav.reset()
                                                shown = it
                                            }, onOpenSettings = {
                                                settingsNav.open(it, from = Destination.CHAT)
                                                shown = Destination.SETTINGS
                                            })
                                        Destination.SETUP -> dev.clavent.ui.setup.SetupScreen(app, onExit = exitSetup)
                                        Destination.APPS ->
                                            dev.clavent.ui.home.AppsScreen(
                                                app,
                                                onBack = leave,
                                                onNavigate = { shown = it },
                                                onNewMiniApp = {
                                                    app.chat.newChat()
                                                    shown = Destination.CHAT
                                                },
                                                onAsk = {
                                                    app.chat.send(it)
                                                    shown = Destination.CHAT
                                                },
                                            )
                                        Destination.AUTOMATION -> Unit
                                        Destination.CHECKLISTS -> dev.clavent.ui.ChecklistScreen(app, onBack = { shown = Destination.CHAT })
                                        Destination.BUDGET ->
                                            FullScreen(
                                                title = stringResource(R.string.nav_budget),
                                                onBack = { shown = Destination.CHAT },
                                            ) {
                                                dev.clavent.budget.ui.BudgetScreen(app, initialTab = budgetTab.value)
                                            }
                                        Destination.HEALTH ->
                                            dev.clavent.health.ui.HealthScreen(
                                                app,
                                                onBack = { shown = Destination.CHAT },
                                                onOpenSettings = {
                                                    settingsNav.open(dev.clavent.ui.settings.SettingsPage.HEALTH, from = Destination.HEALTH)
                                                    shown = Destination.SETTINGS
                                                },
                                                onAsk = {
                                                    app.chat.send(it)
                                                    shown = Destination.CHAT
                                                },
                                            )
                                        Destination.SPORTS ->
                                            dev.clavent.sports.ui.SportsScreen(
                                                app,
                                                onBack = { shown = Destination.CHAT },
                                                onOpenSettings = {
                                                    settingsNav.open(dev.clavent.ui.settings.SettingsPage.SPORTS, from = Destination.SPORTS)
                                                    shown = Destination.SETTINGS
                                                },
                                                onOpenApiKeys = {
                                                    val page = dev.clavent.ui.settings.SettingsPage.API_KEYS
                                                    settingsNav.open(page, from = Destination.SPORTS)
                                                    shown = Destination.SETTINGS
                                                },
                                                onAsk = {
                                                    app.chat.send(it)
                                                    shown = Destination.CHAT
                                                },
                                            )
                                        Destination.GOALS ->
                                            dev.clavent.goals.ui.GoalsScreen(app, onBack = { shown = Destination.CHAT }, onChat = { text ->
                                                if (text == null) app.chatDraft.offer(getString(R.string.goals_draft)) else app.chat.send(text)
                                                shown = Destination.CHAT
                                            }, onWrite = {
                                                app.chatDraft.offer(it)
                                                shown = Destination.CHAT
                                            }, onModels = {
                                                settingsNav.open(dev.clavent.ui.settings.SettingsPage.MODELS, from = Destination.GOALS)
                                                shown = Destination.SETTINGS
                                            }, onSent = { shown = Destination.CHAT })
                                        Destination.OPPORTUNITY ->
                                            dev.clavent.opportunity.ui.OppScreen(app, onBack = { shown = Destination.CHAT }, onChat = {
                                                app.chatDraft.offer(getString(R.string.opp_draft))
                                                shown = Destination.CHAT
                                            }, onModels = {
                                                settingsNav.open(dev.clavent.ui.settings.SettingsPage.MODELS, from = Destination.OPPORTUNITY)
                                                shown = Destination.SETTINGS
                                            })
                                        Destination.FUTURES ->
                                            dev.clavent.ui.futures.FuturesScreen(
                                                app,
                                                onBack = { shown = Destination.CHAT },
                                                initialProposalId = proposalId.value,
                                                initialStrategyId = strategyId.value,
                                                onStrategyShown = { strategyId.value = null },
                                            )
                                        else ->
                                            FullScreen(
                                                showBar = d != Destination.PROACTIVE && (d != Destination.SETTINGS || settingsNav.providerId == null),
                                                title =
                                                    stringResource(
                                                        if (d == Destination.SETTINGS) {
                                                            settingsNav.part?.title ?: settingsPage?.title ?: titleOf(d)
                                                        } else {
                                                            titleOf(d)
                                                        },
                                                    ),
                                                subtitle =
                                                    if (d == Destination.SETTINGS) {
                                                        settingsPage?.subtitle?.takeIf { settingsNav.part == null }?.let { stringResource(it) }
                                                    } else {
                                                        null
                                                    },
                                                onBack =
                                                    if (d == Destination.SETTINGS && !settingsNav.atHome) {
                                                        settingsBack
                                                    } else {
                                                        leave
                                                    },
                                            ) {
                                                when (d) {
                                                    Destination.MEMORY ->
                                                        dev.clavent.ui.MemoryScreen(
                                                            app,
                                                            onOpenLists = { shown = Destination.CHECKLISTS },
                                                            onOpenGaps = {
                                                                settingsNav.open(dev.clavent.ui.settings.SettingsPage.GAPS, from = Destination.MEMORY)
                                                                shown = Destination.SETTINGS
                                                            },
                                                        )
                                                    Destination.PROACTIVE ->
                                                        dev.clavent.ui.DraftsScreen(app, onNavigate = { shown = it }, onOpenSettings = {
                                                            settingsNav.open(
                                                                dev.clavent.ui.settings.SettingsPage.PROACTIVE,
                                                                from = Destination.PROACTIVE,
                                                            )
                                                            shown = Destination.SETTINGS
                                                        }, onBack = parent?.let { p -> { shown = p } })
                                                    Destination.SETTINGS ->
                                                        SettingsScreen(app, onNavigate = {
                                                            fromSettings = it in SETTINGS_SCREENS
                                                            shown = it
                                                        }, nav = settingsNav)
                                                    Destination.DIAGNOSTICS -> DiagnosticsScreen()
                                                    Destination.CHAT, Destination.TODAY, Destination.APPS,
                                                    Destination.AUTOMATION, Destination.CHECKLISTS,
                                                    Destination.BUDGET, Destination.FUTURES, Destination.HEALTH,
                                                    Destination.SPORTS, Destination.GOALS, Destination.OPPORTUNITY, Destination.SETUP,
                                                    -> Unit
                                                }
                                            }
                                    }
                                }
                            }
                        }
                    }
                    // Tasarım 5 · açılış: the Clavent belt on the first cold start of the day.
                    var splash by androidx.compose.runtime.remember { mutableStateOf(showSplash) }
                    if (splash) dev.clavent.ui.ClaventSplashOverlay(onDone = { splash = false })
                }
            }
        }
    }

    /** Whether the splash plays now; playing it marks today as shown. */
    private fun splashToday(
        app: ClaventApp,
        coldStart: Boolean,
    ): Boolean {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val today = java.time.LocalDate.now()
        val last = prefs.getString("splashDay", null)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val off =
            runCatching {
                android.provider.Settings.Global.getFloat(
                    contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            }.getOrDefault(false)
        val show = dev.clavent.ui.ClaventSplash.shouldShow(last, today, coldStart, off)
        if (show) prefs.edit().putString("splashDay", today.toString()).apply()
        return show
    }

    /**
     * First-launch wizard decision (spec §4.1, §6a). An install already in use is marked done once, silently; when
     * nothing is missing the flag is written too.
     */
    private fun decideSetupWizard(
        app: ClaventApp,
        externalRequest: Boolean,
    ): Boolean {
        val settings = app.settings
        val hasKey = app.dshProviders.hasKey(settings.dshProvider.value)
        if (!settings.setupFirstRunChecked) {
            settings.markSetupFirstRunChecked()
            val hasChats = { java.io.File(filesDir, "dsh-log").listFiles { f -> f.extension == "jsonl" }?.isNotEmpty() == true }
            if (dev.clavent.setup.SetupLaunch.seedAsDone(hasKey, hasChats)) settings.setSetupWizardDone(true)
        }
        if (settings.setupWizardDone.value) return false
        val anyMissing =
            // Tasarım 5: the three wizard steps (model, Shizuku, background).
            !hasKey ||
                !getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) ||
                dev.clavent.shizuku.ShizukuShell.refresh() != dev.clavent.shizuku.ShizukuState.READY
        if (!anyMissing) settings.setSetupWizardDone(true)
        return dev.clavent.setup.SetupLaunch.shouldShowOnLaunch(false, externalRequest, anyMissing)
    }

    override fun onResume() {
        super.onResume()
        OnScreen.resumed = true
    }

    override fun onPause() {
        OnScreen.resumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleApprovalLink(intent, application as ClaventApp)
        handleHealthLink(intent, application as ClaventApp)
        // Warm delivery (singleTop): validate exactly as in `onCreate` and apply in place via
        // `WarmNavEffect`. No `recreate()`: its saved-state restore swallowed the new intent's
        // destination (`shown` is rememberSaveable) and landed back on the previous screen.
        val request = resolveLaunchRequest(intent, freshLaunch = true)
        val app = application as ClaventApp
        if (!request.hasExplicitNavigation && intent.action == Intent.ACTION_MAIN && app.startupFailure.value == null) {
            when (launchTargetFor(app.settings.launchScreen.value)) {
                LaunchTarget.PERSONAL_AGENT -> app.chat.openMain()
                LaunchTarget.HOME -> app.chat.newChat()
            }
            warmNavRequest.value = request.copy(destination = Destination.CHAT, seq = ++warmNavSeq)
        } else if (request.hasExplicitNavigation) {
            warmNavRequest.value = request.copy(seq = ++warmNavSeq)
        }
    }

    /** The one strict launch resolution for both entries; [freshLaunch] is false only on a restore. */
    private fun resolveLaunchRequest(
        intent: Intent,
        freshLaunch: Boolean,
    ): NavRequest =
        LaunchNav.resolve(
            LaunchIntent(
                data = intent.dataString,
                tabExtra = intent.getStringExtra(EXTRA_TAB),
                action = intent.action,
                allowNewChat = freshLaunch,
                budgetTab = if (freshLaunch) intent.getIntExtra(EXTRA_BUDGET_TAB, 0) else 0,
                proposalRaw = intent.getStringExtra(EXTRA_PROPOSAL),
                strategyRaw = if (freshLaunch) intent.getStringExtra(EXTRA_STRATEGY) else null,
            ),
        )

    /**
     * UX bulgusu 4: the approval notification carries its pending id; with no such card pending (answered
     * elsewhere, or the process died and its cards with it) the tap gets a clear "no longer valid" notice in
     * the chat and the stale notification is cancelled. A live card just opens the chat via `EXTRA_TAB`.
     */
    private fun handleApprovalLink(
        intent: Intent,
        app: ClaventApp,
    ) {
        val id = intent.getIntExtra(EXTRA_APPROVAL_ID, -1)
        if (id < 0) return
        if (app.approvals.pending.value.none { it.id == id }) {
            app.chat.noticeCurrent(getString(R.string.approval_stale), isError = true)
            getSystemService(NotificationManager::class.java).cancel(id)
        }
    }

    /** A measuring reminder opens the page with the number fields; only a known measurement's name does anything. */
    private fun handleHealthLink(
        intent: Intent,
        app: ClaventApp,
    ) {
        intent.getStringExtra(EXTRA_HEALTH_METRIC)?.let(dev.clavent.health.HealthMetric::byKey)?.let { app.healthOpen.value = it }
        if (intent.getBooleanExtra(EXTRA_HEALTH_TRIAL, false)) app.healthTrialOpen.value = true
    }

    private var chatVisible = false

    override fun onStart() {
        super.onStart()
        // Cold start (perf report #4): boot the engine only after the first frame is posted (the
        // nested postOnAnimation runs after it draws), and ClaventApp sequences that behind the
        // phone-mcp bind, so neither competes with the first frame.
        val app = application as ClaventApp
        if (app.startupFailure.value == null) {
            window.decorView.postOnAnimation {
                window.decorView.postOnAnimation {
                    dev.clavent.perf.recordColdStart(this@MainActivity, app)
                    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && chatVisible) {
                        app.warmUpEngineAfterFirstFrame()
                    }
                }
            }
        }
    }

    /** The latest warm navigation request for `WarmNavEffect`; sequence-keyed so repeats re-apply. */
    private val warmNavRequest = mutableStateOf<NavRequest?>(null)
    private var warmNavSeq = 0L

    /** Entry extras of the latest launch (cold intent or warm request), read by the Budget/Futures screens. */
    private val budgetTab = mutableStateOf(0)
    private val proposalId = mutableStateOf<String?>(null)
    private val strategyId = mutableStateOf<String?>(null)

    enum class LaunchTarget { PERSONAL_AGENT, HOME }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_HEALTH_METRIC = "health_metric"
        const val EXTRA_HEALTH_TRIAL = "health_trial"

        /** Mirrors `ApprovalCenter.EXTRA_APPROVAL_ID`. */
        const val EXTRA_APPROVAL_ID = "approval_id"
        const val EXTRA_PROPOSAL = "futures_proposal"
        const val EXTRA_STRATEGY = "futures_strategy"

        /** Which Budget tab opens (the investment notification opens [BUDGET_TAB_INVEST]). */
        const val EXTRA_BUDGET_TAB = "budget_tab"
        const val BUDGET_TAB_INVEST = 2
        const val ACTION_NEW_CHAT = "dev.clavent.action.NEW_CHAT"

        /** An explicit request (shortcut, notification, widget) always wins; otherwise the wizard or chat. */
        fun launchDestination(
            requested: Destination?,
            showWizard: Boolean,
        ): Destination = requested ?: if (showWizard) Destination.SETUP else Destination.CHAT

        /** Which chat a plain launcher start opens, from the opening-screen choice. */
        fun launchTargetFor(screen: AppSettings.LaunchScreen): MainActivity.LaunchTarget =
            when (screen) {
                AppSettings.LaunchScreen.PERSONAL_AGENT -> MainActivity.LaunchTarget.PERSONAL_AGENT
                AppSettings.LaunchScreen.HOME -> MainActivity.LaunchTarget.HOME
            }

        /** Accepts today's names and the old tab names still sent by shortcuts, notifications and the widget. */
        fun destinationOf(name: String): Destination? =
            when (name) {
                "SETUP" -> Destination.SETTINGS
                "DIAG" -> Destination.DIAGNOSTICS
                else -> runCatching { Destination.valueOf(name) }.getOrNull()
            }

        /**
         * Parses an `clavent://open/<screen>` deep link. Navigation only: scheme, host and the first path
         * segment are checked against the [OpenScreens] allowlist; the query, the fragment and any extras
         * never reach a tool, a message or an action. Unknown or malformed links return null (home).
         */
        fun deepLinkDestination(data: String?): Destination? =
            dev.clavent.tools.apps.deepLinkSegment(data)
                ?.let { OpenScreens.destinationName(it) }
                ?.let(::destinationOf)

        private val destinationTitles =
            mapOf(
                Destination.CHAT to R.string.tab_chat,
                Destination.TODAY to R.string.today_title,
                Destination.APPS to R.string.apps_title,
                Destination.AUTOMATION to R.string.tab_automation,
                Destination.CHECKLISTS to R.string.nav_checklists,
                Destination.BUDGET to R.string.nav_budget,
                Destination.MEMORY to R.string.nav_memory,
                Destination.FUTURES to R.string.nav_futures,
                Destination.HEALTH to R.string.settings_health,
                Destination.SPORTS to R.string.sports_title,
                Destination.PROACTIVE to PR.string.proactive_title,
                Destination.GOALS to R.string.goals_title,
                Destination.OPPORTUNITY to R.string.opp_title,
                Destination.SETTINGS to R.string.tab_settings,
                Destination.DIAGNOSTICS to R.string.tab_diag,
                Destination.SETUP to R.string.setup_title,
            )

        private fun titleOf(d: Destination): Int = destinationTitles.getValue(d)
    }
}

/** A destination other than chat: back arrow (if any), title, then the screen. */
@Composable
private fun FullScreen(
    title: String,
    subtitle: String? = null,
    showBar: Boolean = true,
    onBack: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (showBar) {
            CpTopBar(
                title,
                subtitle = subtitle,
                leading =
                    onBack?.let {
                            back ->
                        {
                            CpIconButton(
                                CpIcons.ArrowBack,
                                stringResource(R.string.back),
                                back,
                                tint = Cp.colors.labelPrimary,
                            )
                        }
                    },
            )
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

/** The screens a settings page may open; back from them leads to the settings. */
private val SETTINGS_SCREENS = setOf(Destination.AUTOMATION, Destination.APPS, Destination.MEMORY, Destination.DIAGNOSTICS)

private typealias SettingsNav = dev.clavent.ui.settings.SettingsNav
