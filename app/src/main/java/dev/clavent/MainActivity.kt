package dev.clavent

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import dev.clavent.budget.ui.BudgetScreen
import dev.clavent.goals.ui.GoalsScreen
import dev.clavent.health.HealthMetric
import dev.clavent.health.ui.HealthScreen
import dev.clavent.keepalive.KeepAliveService
import dev.clavent.opportunity.ui.OppScreen
import dev.clavent.perf.PerfColdStart
import dev.clavent.perf.recordColdStart
import dev.clavent.setup.SetupLaunch
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.social.SocialScreen
import dev.clavent.sports.ui.SportsScreen
import dev.clavent.tools.apps.OpenScreens
import dev.clavent.tools.apps.deepLinkSegment
import dev.clavent.ui.AreaRoom
import dev.clavent.ui.AreasScreen
import dev.clavent.ui.AutomationScreen
import dev.clavent.ui.ChatScreen
import dev.clavent.ui.ChecklistScreen
import dev.clavent.ui.ClaventSplash
import dev.clavent.ui.ClaventSplashOverlay
import dev.clavent.ui.CountryScreen
import dev.clavent.ui.CrewScreen
import dev.clavent.ui.DiagnosticsScreen
import dev.clavent.ui.DraftsScreen
import dev.clavent.ui.LedgerScreen
import dev.clavent.ui.MemoryScreen
import dev.clavent.ui.MenuScreen
import dev.clavent.ui.Room
import dev.clavent.ui.SettingsScreen
import dev.clavent.ui.futures.FuturesScreen
import dev.clavent.ui.futures.VadeliGate
import dev.clavent.ui.home.AppsScreen
import dev.clavent.ui.home.openCalendar
import dev.clavent.ui.moduleDestination
import dev.clavent.ui.nav.BottomBar
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.nav.MainTab
import dev.clavent.ui.nav.tabOf
import dev.clavent.ui.navigationParent
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.applyBackKey
import dev.clavent.ui.setup.SetupScreen
import dev.clavent.ui.startupRecoveryScreen
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.ClearBars
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WindowNight
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import dev.clavent.ui.theme.readable
import dev.clavent.ui.welcome.WelcomeScreen
import java.io.File
import java.time.LocalDate
import dev.clavent.proactive.R as PR

@OptIn(ExperimentalLayoutApi::class)
class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        PerfColdStart.markStart()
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
        if (req.newChat && app.startupFailure.value == null) app.chat.goHome(prewarm = false)
        if (savedInstanceState == null && intent.action == Intent.ACTION_MAIN && app.startupFailure.value == null) {
            app.chat.goHome(prewarm = false)
        }
        // Deep links (`clavent://open/<screen>`) only navigate: LaunchNav applies the same strict
        // allowlist on this cold path and in `onNewIntent`; query, fragment and extras never act.
        // A computer's square only puts its question on the page; nothing is paired before the user says yes there.
        if (savedInstanceState == null && app.startupFailure.value == null) app.pc.desk.offer(intent.dataString)
        budgetTab.value = req.budgetTab
        proposalId.value = req.proposalId
        strategyId.value = req.strategyId
        val showWizard =
            app.startupFailure.value == null && savedInstanceState == null &&
                decideSetupWizard(app, externalRequest = req.destination != null)
        // Draw edge to edge and handle insets in Compose: with targetSdk 28 adjustResize alone does not always keep the
        // composer above the keyboard.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Somebody new is greeted (ADR-0124); the waking face takes the place of the day's short opening.
        val greets = showWizard && !app.dshProviders.hasKey(app.settings.dshProvider.value)
        val showSplash = !greets && splashToday(coldStart = savedInstanceState == null)

        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
                ClearBars()
                val failure = app.startupFailure.collectAsState().value
                if (failure != null) {
                    startupRecoveryScreen(failure)
                }
                if (failure == null) {
                    var shown by rememberSaveable { mutableStateOf(launchDestination(req.destination, showWizard)) }
                    SideEffect { chatVisible = shown == Destination.CHAT }
                    var fromSettings by rememberSaveable { mutableStateOf(false) }
                    var fromMenu by rememberSaveable { mutableStateOf(false) }
                    var fromAreas by rememberSaveable { mutableStateOf(false) }
                    var crewTarget by rememberSaveable { mutableStateOf<Destination?>(null) }
                    val parent = navigationParent(shown, crewTarget, fromSettings, fromAreas, fromMenu)
                    LaunchedEffect(shown) {
                        if (shown != crewTarget && shown != Destination.SETTINGS) crewTarget = null
                        if (shown != crewTarget && shown != Destination.SETTINGS && shown !in SETTINGS_SCREENS) fromSettings = false
                        if (shown == Destination.MENU) fromMenu = true
                        if (shown == Destination.AREAS) fromAreas = true
                        val top = shown == Destination.CHAT || shown == Destination.TODAY || shown == Destination.LEDGER
                        if (top) fromMenu = false
                        if (top || shown == Destination.MENU) fromAreas = false
                    }
                    val leave = {
                        shown = parent ?: Destination.CHAT
                        if (shown != Destination.CREW) fromSettings = false
                    }
                    var welcomes by rememberSaveable { mutableStateOf(greets) }
                    val exitSetup = {
                        app.settings.setSetupWizardDone(true)
                        welcomes = false
                        shown = Destination.CHAT
                    }
                    val settingsNav =
                        androidx.compose.runtime.remember { SettingsNav.deepLinked(intent.dataString) }
                    val settingsBack = { settingsNav.applyBackKey(Destination.CHAT) { shown = it } }
                    WarmNavEffect(
                        warmNavRequest.value,
                        settingsNav,
                        WarmActions(
                            { app.chat.goHome() },
                            {
                                crewTarget = null
                                shown = it
                            },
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
                    SideEffect { OnScreen.place = NavPlace(shown, settingsPage) }
                    val states = rememberSaveableStateHolder()
                    var pageAt by androidx.compose.runtime.remember { mutableStateOf(Rect.Zero) }
                    // Surface, not a bare Box: it sets the default text colour that Scaffold used to provide.
                    androidx.compose.material3.Surface(
                        Modifier.fillMaxSize().page().drawBehind { WindowNight.draw(this, pageAt) }
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                            .navigationBarsPadding().imePadding().onGloballyPositioned { pageAt = it.boundsInWindow() },
                        color = pageGround,
                        contentColor = Cp.colors.labelPrimary,
                    ) {
                        // Each destination keeps its own saved state (draft, scroll position, open sections) while another is shown.
                        val openPage = { page: SettingsPage ->
                            settingsNav.open(page, from = shown)
                            shown = Destination.SETTINGS
                        }
                        val run by app.chat.current.collectAsState()
                        val said by app.chat.items.collectAsState()
                        val emptyChat = said.isEmpty() && app.chat.isHome(run)
                        val tab = tabOf(shown, emptyChat).takeIf { !WindowInsets.isImeVisible }
                        Column(Modifier.fillMaxSize()) {
                            Crossfade(shown, Modifier.weight(1f), animationSpec = Motion.fade(Motion.FAST), label = "destination") { d ->
                                states.SaveableStateProvider(d.name) {
                                    // The home and the waking fill the screen; every other page is a column that stays easy to read.
                                    val wide = d == Destination.CHAT || d == Destination.TODAY || (d == Destination.SETUP && welcomes)
                                    CompositionLocalProvider(LocalOpenSettingsPage provides openPage) {
                                        Box(if (wide) Modifier.fillMaxSize() else Modifier.fillMaxHeight().readable()) {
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
                                                Destination.SETUP ->
                                                    if (welcomes) {
                                                        WelcomeScreen(app) { job ->
                                                            exitSetup()
                                                            if (job != null) app.chat.send(job)
                                                        }
                                                    } else {
                                                        SetupScreen(app, onExit = exitSetup)
                                                    }
                                                Destination.APPS ->
                                                    AppsScreen(
                                                        onBack = leave,
                                                        onAsk = {
                                                            app.chat.openMain()
                                                            app.chat.send(it)
                                                            shown = Destination.CHAT
                                                        },
                                                    )
                                                Destination.AUTOMATION -> AutomationScreen(app, onBack = leave)
                                                Destination.CHECKLISTS ->
                                                    FullScreen(stringResource(R.string.nav_checklists), onBack = leave) {
                                                        ChecklistScreen(app, onBack = leave)
                                                    }
                                                Destination.BUDGET -> {
                                                    AreaRoom(app, Room.BUDGET, stringResource(R.string.nav_budget), leave, { shown = Destination.CREW }) {
                                                        FullScreen(
                                                            title = stringResource(R.string.nav_budget),
                                                            onBack = leave,
                                                        ) {
                                                            BudgetScreen(app, initialTab = budgetTab.value)
                                                        }
                                                    }
                                                }
                                                Destination.INVEST -> {
                                                    AreaRoom(app, Room.INVEST, stringResource(R.string.nav_invest), leave, { shown = Destination.CREW }) {
                                                        FullScreen(title = stringResource(R.string.nav_invest), onBack = leave) {
                                                            BudgetScreen(app, initialTab = BUDGET_TAB_INVEST)
                                                        }
                                                    }
                                                }
                                                Destination.HEALTH -> {
                                                    AreaRoom(app, Room.HEALTH, stringResource(R.string.settings_health), leave, { shown = Destination.CREW }) {
                                                        HealthScreen(
                                                            app,
                                                            onBack = leave,
                                                            onOpenSettings = {
                                                                settingsNav.open(SettingsPage.HEALTH, from = Destination.HEALTH)
                                                                shown = Destination.SETTINGS
                                                            },
                                                            onAsk = {
                                                                app.chat.openMain()
                                                                app.chat.send(it)
                                                                shown = Destination.CHAT
                                                            },
                                                        )
                                                    }
                                                }
                                                Destination.SPORTS -> {
                                                    AreaRoom(app, Room.SPORTS, stringResource(R.string.sports_title), leave, { shown = Destination.CREW }) {
                                                        SportsScreen(
                                                            app,
                                                            onBack = leave,
                                                            onOpenSettings = {
                                                                settingsNav.open(SettingsPage.SPORTS, from = Destination.SPORTS)
                                                                shown = Destination.SETTINGS
                                                            },
                                                            onOpenApiKeys = {
                                                                val page = SettingsPage.API_KEYS
                                                                settingsNav.open(page, from = Destination.SPORTS)
                                                                shown = Destination.SETTINGS
                                                            },
                                                            onAsk = {
                                                                app.chat.openMain()
                                                                app.chat.send(it)
                                                                shown = Destination.CHAT
                                                            },
                                                        )
                                                    }
                                                }
                                                Destination.GOALS -> {
                                                    AreaRoom(app, Room.GOALS, stringResource(R.string.goals_title), leave, { shown = Destination.CREW }) {
                                                        GoalsScreen(app, onBack = leave, onChat = { text ->
                                                            app.chat.openMain()
                                                            if (text == null) app.chatDraft.offer(getString(R.string.goals_draft)) else app.chat.send(text)
                                                            shown = Destination.CHAT
                                                        }, onWrite = {
                                                            app.chat.openMain()
                                                            app.chatDraft.offer(it)
                                                            shown = Destination.CHAT
                                                        }, onModels = {
                                                            settingsNav.open(SettingsPage.MODELS, from = Destination.GOALS)
                                                            shown = Destination.SETTINGS
                                                        }, onSent = { shown = Destination.CHAT })
                                                    }
                                                }
                                                Destination.OPPORTUNITY -> {
                                                    AreaRoom(app, Room.OPPORTUNITY, stringResource(R.string.opp_title), leave, { shown = Destination.CREW }) {
                                                        OppScreen(app, onBack = leave, onChat = {
                                                            app.chatDraft.offer(getString(R.string.opp_draft))
                                                            shown = Destination.CHAT
                                                        }, onModels = {
                                                            settingsNav.open(SettingsPage.MODELS, from = Destination.OPPORTUNITY)
                                                            shown = Destination.SETTINGS
                                                        })
                                                    }
                                                }
                                                Destination.SOCIAL -> {
                                                    AreaRoom(app, Room.SOCIAL, stringResource(R.string.sm_title), leave, { shown = Destination.CREW }) {
                                                        FullScreen(title = stringResource(R.string.sm_title), onBack = leave) {
                                                            SocialScreen(
                                                                app,
                                                                onAccounts = {
                                                                    settingsNav.open(SettingsPage.ACCOUNTS, from = Destination.SOCIAL)
                                                                    shown = Destination.SETTINGS
                                                                },
                                                                onAsk = {
                                                                    app.chat.openMain()
                                                                    app.chat.send(it)
                                                                    shown = Destination.CHAT
                                                                },
                                                            )
                                                        }
                                                    }
                                                }
                                                Destination.MENU ->
                                                    MenuScreen(
                                                        app,
                                                        onNavigate = {
                                                            if (it == Destination.SETTINGS) settingsNav.reset()
                                                            shown = it
                                                        },
                                                        onChat = { shown = Destination.CHAT },
                                                        onNotebook = {
                                                            settingsNav.open(SettingsPage.NOTEBOOK, from = Destination.MENU)
                                                            shown = Destination.SETTINGS
                                                        },
                                                        onInvest = {
                                                            shown = Destination.INVEST
                                                        },
                                                    )
                                                Destination.AREAS ->
                                                    AreasScreen(
                                                        app,
                                                        onBack = leave,
                                                        onRoom = { r ->
                                                            if (r == Room.CALENDAR) {
                                                                openCalendar(this@MainActivity)
                                                            } else {
                                                                r.moduleDestination?.let { shown = it }
                                                            }
                                                        },
                                                        onAsk = {
                                                            app.chat.openMain()
                                                            app.chatDraft.offer(it)
                                                            shown = Destination.CHAT
                                                        },
                                                        onCrew = { shown = Destination.CREW },
                                                    )
                                                Destination.LEDGER ->
                                                    LedgerScreen(
                                                        app,
                                                        onNavigate = { shown = it },
                                                        onDetails = {
                                                            settingsNav.open(SettingsPage.WHAT_DID_I_DO, from = Destination.LEDGER)
                                                            shown = Destination.SETTINGS
                                                        },
                                                        onCost = {
                                                            settingsNav.open(SettingsPage.USAGE, from = Destination.LEDGER)
                                                            shown = Destination.SETTINGS
                                                        },
                                                    )
                                                Destination.CREW ->
                                                    FullScreen(stringResource(R.string.tab_agents), onBack = leave) {
                                                        CrewScreen(
                                                            app,
                                                            onSettings = { page ->
                                                                val target =
                                                                    when (page) {
                                                                        SettingsPage.AUTOMATION -> Destination.AUTOMATION
                                                                        SettingsPage.MINI_APPS -> Destination.APPS
                                                                        else -> null
                                                                    }
                                                                if (target != null) {
                                                                    crewTarget = target
                                                                    shown = target
                                                                } else {
                                                                    settingsNav.open(page, from = Destination.CREW)
                                                                    shown = Destination.SETTINGS
                                                                }
                                                            },
                                                            onDirectory = { shown = Destination.MENU },
                                                            onPlan = { draft ->
                                                                app.chat.openMain()
                                                                app.chatDraft.offer(draft)
                                                                shown = Destination.CHAT
                                                            },
                                                            onRoom = { room ->
                                                                room.moduleDestination?.let {
                                                                    crewTarget = it
                                                                    shown = it
                                                                }
                                                            },
                                                            onNew = {
                                                                app.chat.openMain()
                                                                app.chatDraft.offer(getString(R.string.crew_new_draft))
                                                                shown = Destination.CHAT
                                                            },
                                                            onOwn = {
                                                                settingsNav.open(SettingsPage.SUBAGENT_TEMPLATES, from = Destination.CREW)
                                                                shown = Destination.SETTINGS
                                                            },
                                                            onLedger = { shown = Destination.LEDGER },
                                                            onLessons = { shown = Destination.MEMORY },
                                                            onPc = {
                                                                crewTarget = Destination.PC
                                                                shown = Destination.PC
                                                            },
                                                        )
                                                    }
                                                Destination.COUNTRY ->
                                                    FullScreen(stringResource(R.string.nav_country), onBack = leave) { CountryScreen(app) }
                                                Destination.PC -> dev.clavent.ui.pc.PcScreen(app, onBack = leave)
                                                Destination.FUTURES -> {
                                                    AreaRoom(app, Room.FUTURES, stringResource(R.string.futures_settings), leave, { shown = Destination.CREW }) {
                                                        VadeliGate(
                                                            app,
                                                            { door -> FullScreen(stringResource(R.string.nav_futures), onBack = leave) { Box(Modifier.padding(horizontal = Space.page)) { door() } } },
                                                        ) {
                                                            FuturesScreen(
                                                                app,
                                                                onBack = leave,
                                                                initialProposalId = proposalId.value,
                                                                initialStrategyId = strategyId.value,
                                                                onStrategyShown = { strategyId.value = null },
                                                            )
                                                        }
                                                    }
                                                }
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
                                                                MemoryScreen(
                                                                    app,
                                                                    onSourceChat = { id ->
                                                                        app.chat.open(id)
                                                                        shown = Destination.CHAT
                                                                    },
                                                                    onOpenLists = { shown = Destination.CHECKLISTS },
                                                                    onOpenGaps = {
                                                                        settingsNav.open(SettingsPage.GAPS, from = Destination.MEMORY)
                                                                        shown = Destination.SETTINGS
                                                                    },
                                                                )
                                                            Destination.PROACTIVE ->
                                                                AreaRoom(
                                                                    app,
                                                                    Room.PROACTIVE,
                                                                    stringResource(PR.string.proactive_title),
                                                                    parent?.let {
                                                                            p ->
                                                                        { shown = p }
                                                                    },
                                                                    { shown = Destination.CREW },
                                                                ) {
                                                                    DraftsScreen(app, onNavigate = { shown = it }, onOpenSettings = {
                                                                        settingsNav.open(
                                                                            SettingsPage.PROACTIVE,
                                                                            from = Destination.PROACTIVE,
                                                                        )
                                                                        shown = Destination.SETTINGS
                                                                    }, onBack = parent?.let { p -> { shown = p } })
                                                                }
                                                            Destination.SETTINGS ->
                                                                SettingsScreen(app, onNavigate = {
                                                                    fromSettings = it in SETTINGS_SCREENS
                                                                    shown = it
                                                                }, nav = settingsNav)
                                                            Destination.DIAGNOSTICS -> DiagnosticsScreen()
                                                            Destination.CHAT, Destination.TODAY, Destination.APPS,
                                                            Destination.AUTOMATION, Destination.CHECKLISTS,
                                                            Destination.BUDGET, Destination.INVEST, Destination.FUTURES, Destination.HEALTH,
                                                            Destination.SPORTS, Destination.GOALS, Destination.OPPORTUNITY, Destination.SOCIAL, Destination.SETUP,
                                                            Destination.MENU, Destination.AREAS, Destination.LEDGER, Destination.CREW, Destination.COUNTRY, Destination.PC,
                                                            -> Unit
                                                        }
                                                    }
                                            }
                                        }
                                    }
                                }
                            }
                            if (tab != null) {
                                BottomBar(tab) { to ->
                                    when (to) {
                                        MainTab.HOME -> {
                                            app.chat.goHome()
                                            shown = Destination.CHAT
                                        }
                                        MainTab.CHAT -> {
                                            app.chat.openMain()
                                            shown = Destination.CHAT
                                        }
                                        MainTab.AGENTS -> shown = Destination.CREW
                                        MainTab.LEDGER -> shown = Destination.LEDGER
                                    }
                                }
                            }
                        }
                    }
                    // Tasarım 5 · açılış: the Clavent belt on the first cold start of the day.
                    var splash by androidx.compose.runtime.remember { mutableStateOf(showSplash) }
                    if (splash) ClaventSplashOverlay(onDone = { splash = false })
                }
            }
        }
    }

    /** Whether the splash plays now; playing it marks today as shown. */
    private fun splashToday(coldStart: Boolean): Boolean {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val today = LocalDate.now()
        val last = prefs.getString("splashDay", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val off =
            runCatching {
                android.provider.Settings.Global.getFloat(
                    contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) == 0f
            }.getOrDefault(false)
        val show = ClaventSplash.shouldShow(last, today, coldStart, off)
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
            val hasChats = { File(filesDir, "dsh-log").listFiles { f -> f.extension == "jsonl" }?.isNotEmpty() == true }
            if (SetupLaunch.seedAsDone(hasKey, hasChats)) settings.setSetupWizardDone(true)
        }
        if (settings.setupWizardDone.value) return false
        val anyMissing =
            // Tasarım 5: the three wizard steps (model, Shizuku, background).
            !hasKey ||
                !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) ||
                ShizukuShell.refresh() != ShizukuState.READY
        if (!anyMissing) settings.setSetupWizardDone(true)
        return SetupLaunch.shouldShowOnLaunch(false, externalRequest, anyMissing)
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
        if (app.startupFailure.value == null) app.pc.desk.offer(intent.dataString)
        if (!request.hasExplicitNavigation && intent.action == Intent.ACTION_MAIN && app.startupFailure.value == null) {
            app.chat.goHome()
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
        intent.getStringExtra(EXTRA_HEALTH_METRIC)?.let(HealthMetric::byKey)?.let { app.healthDesk.metricOpen.value = it }
        if (intent.getBooleanExtra(EXTRA_HEALTH_TRIAL, false)) app.healthDesk.trialOpen.value = true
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
                    recordColdStart(this@MainActivity, app)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && chatVisible) {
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
            deepLinkSegment(data)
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
                Destination.INVEST to R.string.nav_invest,
                Destination.MEMORY to R.string.nav_memory,
                Destination.FUTURES to R.string.nav_futures,
                Destination.HEALTH to R.string.settings_health,
                Destination.SPORTS to R.string.sports_title,
                Destination.PROACTIVE to PR.string.proactive_title,
                Destination.GOALS to R.string.goals_title,
                Destination.OPPORTUNITY to R.string.opp_title,
                Destination.SOCIAL to R.string.sm_title,
                Destination.SETTINGS to R.string.tab_settings,
                Destination.DIAGNOSTICS to R.string.tab_diag,
                Destination.SETUP to R.string.setup_title,
                Destination.MENU to R.string.nav_menu,
                Destination.AREAS to R.string.nav_areas,
                Destination.LEDGER to R.string.nav_ledger,
                Destination.CREW to R.string.nav_crew,
                Destination.COUNTRY to R.string.nav_country,
                Destination.PC to R.string.pc_title,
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
private val SETTINGS_SCREENS = setOf(Destination.AUTOMATION, Destination.APPS, Destination.MEMORY, Destination.DIAGNOSTICS, Destination.CREW, Destination.COUNTRY, Destination.PC)

private typealias SettingsNav = dev.clavent.ui.settings.SettingsNav
