package dev.clavent.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.backup.backupPage
import dev.clavent.budget.db.MainMoneyPrefs
import dev.clavent.country.Home
import dev.clavent.engine.Crew
import dev.clavent.engine.CrewStore
import dev.clavent.exam.ui.ExamPage
import dev.clavent.futures.FuturesEnv
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthPrefs
import dev.clavent.health.ui.HealthLimitFields
import dev.clavent.health.ui.LIMIT_METRICS
import dev.clavent.policy.AppAccessStore
import dev.clavent.settings.AppSettings
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.setup.SetupLinks
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.support.CoffeePage
import dev.clavent.ui.futures.FuturesSettingsSection
import dev.clavent.ui.futures.VadeliGate
import dev.clavent.ui.gaps.GapsPage
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.owntools.OwnToolsPage
import dev.clavent.ui.search.ArchiveSearchPage
import dev.clavent.ui.settings.AboutPage
import dev.clavent.ui.settings.AccountsPage
import dev.clavent.ui.settings.AgentLimitsPage
import dev.clavent.ui.settings.ApiKeysPage
import dev.clavent.ui.settings.AppAccessPage
import dev.clavent.ui.settings.AppearancePage
import dev.clavent.ui.settings.ConversationPage
import dev.clavent.ui.settings.DecisionSection
import dev.clavent.ui.settings.ExportCentrePage
import dev.clavent.ui.settings.FeedbackPage
import dev.clavent.ui.settings.GithubPage
import dev.clavent.ui.settings.GoalSettingsPage
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.settings.HOME_SUBJECTS
import dev.clavent.ui.settings.HealthFix
import dev.clavent.ui.settings.HomeRow
import dev.clavent.ui.settings.LicensesPage
import dev.clavent.ui.settings.LimitsPage
import dev.clavent.ui.settings.LinksPage
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.LocalSettingsNav
import dev.clavent.ui.settings.MailPage
import dev.clavent.ui.settings.McpSkillsPage
import dev.clavent.ui.settings.NotebookPage
import dev.clavent.ui.settings.NotificationsPage
import dev.clavent.ui.settings.PhoneControlPage
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainFold
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.settings.PrivacyPage
import dev.clavent.ui.settings.ProactivePage
import dev.clavent.ui.settings.ReleaseNotesPage
import dev.clavent.ui.settings.SETTINGS_PART_ITEMS
import dev.clavent.ui.settings.SecurityApprovalsPage
import dev.clavent.ui.settings.SettingsBack
import dev.clavent.ui.settings.SettingsFound
import dev.clavent.ui.settings.SettingsGroup
import dev.clavent.ui.settings.SettingsHomeActs
import dev.clavent.ui.settings.SettingsHomeUi
import dev.clavent.ui.settings.SettingsHomeView
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SettingsTrouble
import dev.clavent.ui.settings.SportsPage
import dev.clavent.ui.settings.StitchSearchField
import dev.clavent.ui.settings.SubagentTemplatesPage
import dev.clavent.ui.settings.TellPage
import dev.clavent.ui.settings.Way
import dev.clavent.ui.settings.appearanceThemeLabelRes
import dev.clavent.ui.settings.approvalGrantsPage
import dev.clavent.ui.settings.approvalModeIndex
import dev.clavent.ui.settings.backupLine
import dev.clavent.ui.settings.batteryExemptionSpecs
import dev.clavent.ui.settings.cannotRes
import dev.clavent.ui.settings.cutSentence
import dev.clavent.ui.settings.cutWays
import dev.clavent.ui.settings.fixLabel
import dev.clavent.ui.settings.healthFix
import dev.clavent.ui.settings.limitsLine
import dev.clavent.ui.settings.liveSettings
import dev.clavent.ui.settings.mainPage
import dev.clavent.ui.settings.onBackKey
import dev.clavent.ui.settings.rememberHealthInputs
import dev.clavent.ui.settings.rememberQuietNight
import dev.clavent.ui.settings.searchSettings
import dev.clavent.ui.settings.startFirstSpec
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.PageScaffold
import dev.clavent.ui.theme.Space
import java.util.Locale

/**
 * Everything the user can set (maketler-13): a home of eight subjects that each say how they stand; a page is one
 * sentence and a few rows. [nav] is hoisted so the top bar's back arrow and title follow the open page.
 */
@Composable
fun SettingsScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    nav: SettingsNav = remember { SettingsNav() },
) {
    val resumed = rememberResumeCount()
    val page = nav.current
    BackHandler(enabled = !nav.atHome) {
        (nav.onBackKey(Destination.CHAT) as? SettingsBack.Go)?.let { onNavigate(it.to) }
    }
    if (page == null) {
        SettingsHome(app, nav, onNavigate, resumed)
    } else {
        PageScaffold(scrollable = nav.providerId == null, scroll = nav.scroll) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                // E8: a search result's row scrolls into view and flashes (searchAnchor).
                CompositionLocalProvider(
                    LocalSettingsFocus provides nav.focus,
                    LocalSettingsNav provides nav,
                    LocalOpenSettingsPage provides { p -> openSettingsPage(nav, onNavigate, p) },
                ) {
                    SettingsPageBody(app, page, onNavigate, resumed)
                }
            }
        }
    }
}

/** Opens [page] over the settings, or the screen of its own that some pages have. */
internal fun openSettingsPage(
    nav: SettingsNav,
    onNavigate: (Destination) -> Unit,
    page: SettingsPage,
) = when (page) {
    SettingsPage.AUTOMATION -> onNavigate(Destination.AUTOMATION)
    SettingsPage.MINI_APPS -> onNavigate(Destination.APPS)
    SettingsPage.MEMORY -> onNavigate(Destination.MEMORY)
    SettingsPage.DIAGNOSTICS -> onNavigate(Destination.DIAGNOSTICS)
    SettingsPage.PC -> onNavigate(Destination.PC)
    else -> nav.open(page)
}

@Composable
private fun SettingsHome(
    app: ClaventApp,
    nav: SettingsNav,
    onNavigate: (Destination) -> Unit,
    resumed: Int,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val health = rememberHealthInputs(resumed)
    val heldSince by app.hold.since.collectAsState()
    val res = context.resources
    val locale = res.configuration.locales[0]
    val hits = remember(query, locale) { searchSettings(query, res::getString, locale) }
    val live = remember(app) { liveSettings(app) }
    val open = { page: SettingsPage -> openSettingsPage(nav, onNavigate, page) }
    val found: (@Composable ColumnScope.() -> Unit) = {
        SettingsFound(
            query,
            hits,
            live,
            onOpen = { h ->
                query = ""
                val item = h.item
                if (item == null) {
                    open(h.page)
                } else {
                    open(h.page)
                    if (nav.current == h.page) nav.open(h.page, context.getString(item), part = SETTINGS_PART_ITEMS[item])
                }
            },
            onAsk = {
                query = ""
                app.chatDraft.offer(it)
                onNavigate(Destination.CHAT)
            },
        )
    }
    val trouble = settingsTrouble(app, health, resumed, { fixHealth(context, health, it, open) }) { open(SettingsPage.FUTURES) }
    PageScaffold(scroll = nav.scroll) {
        val crew = remember(resumed) { CrewStore(app.filesDir).state().let { s -> Crew.all.count { s.works(it.id, System.currentTimeMillis()) } } }
        SettingsHomeView(
            ui = SettingsHomeUi(trouble, homeRows(app, health, resumed), heldSince != null, crew),
            acts =
                SettingsHomeActs(
                    subject = { open(it.mainPage()) },
                    pause = { if (it) app.hold.hold() else app.hold.release() },
                    crew = { onNavigate(Destination.CREW) },
                ),
            found = found.takeIf { query.isNotBlank() },
        ) {
            StitchSearchField(query, { query = it })
        }
    }
}

/** The one thing that waits for the user: the most pressing cut way out, else Vadeli looking for a demo key that is not there. */
@Composable
private fun settingsTrouble(
    app: ClaventApp,
    health: HealthInputs,
    resumed: Int,
    onFix: (HealthIssue) -> Unit,
    onFutures: () -> Unit,
): SettingsTrouble? {
    val way = dev.clavent.settings.Health.top(health)?.let { issue -> Way.entries.first { it.issue == issue } }
    if (way != null) {
        return SettingsTrouble(
            cutSentence(way, health),
            stringResource(R.string.links_cannot, stringResource(way.cannotRes())),
            fixLabel(way, health.shizuku),
        ) { onFix(way.issue) }
    }
    val demo by app.futuresSettings.useTestnet.collectAsState()
    val keyElsewhere =
        remember(resumed, demo) {
            demo && !app.futuresSettings.hasCredentials(FuturesEnv.DEMO) && app.futuresSettings.hasCredentials(FuturesEnv.REAL)
        }
    if (!keyElsewhere) return null
    return SettingsTrouble(stringResource(R.string.home_wait_demo), stringResource(R.string.home_wait_demo_text), stringResource(R.string.home_wait_demo_go), onFutures)
}

/** How each subject stands, read from where each is kept. */
@Composable
private fun homeRows(
    app: ClaventApp,
    health: HealthInputs,
    resumed: Int,
): List<HomeRow> {
    val context = LocalContext.current
    val model by app.settings.dshModel.collectAsState()
    val mode by app.settings.workMode.collectAsState()
    val full by app.approvals.fullActive.collectAsState()
    val rules by AppAccessStore.shared(context).rules.collectAsState()
    val style by app.settings.personality.collectAsState()
    val name by app.settings.userName.collectAsState()
    val theme by app.settings.theme.collectAsState()
    val backupAt by app.settings.lastBackupAt.collectAsState()
    val quiet = rememberQuietNight(resumed).value
    val allowed = remember(resumed) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val cut = cutWays(health).size
    return HOME_SUBJECTS.map { group ->
        when (group) {
            SettingsGroup.LIMITS -> HomeRow(group, limitsLine(app))
            SettingsGroup.MODEL ->
                HomeRow(
                    group,
                    if (cut == 0) model.ifBlank { null } else pluralStringResource(R.plurals.links_say_cut, cut, cut),
                    warn = cut > 0,
                )
            SettingsGroup.ASK ->
                HomeRow(
                    group,
                    stringResource(
                        when (approvalModeIndex(mode, full)) {
                            0 -> R.string.home_mode_ask
                            1 -> R.string.home_mode_weighty
                            else -> R.string.home_mode_full
                        },
                    ),
                )
            SettingsGroup.LOOK ->
                HomeRow(group, if (rules.isEmpty()) stringResource(R.string.look_no_rules) else pluralStringResource(R.plurals.look_rules, rules.size, rules.size))
            SettingsGroup.TELL ->
                HomeRow(
                    group,
                    when {
                        !allowed -> stringResource(R.string.tell_row_off)
                        quiet.on -> stringResource(R.string.tell_row_quiet, quiet.from, quiet.to)
                        else -> stringResource(R.string.tell_row_loud)
                    },
                    warn = !allowed,
                )
            SettingsGroup.TALK ->
                HomeRow(
                    group,
                    listOfNotNull(
                        AppSettings.PERSONALITIES.firstOrNull { it.first == style }?.let { stringResource(it.second) },
                        name.ifBlank { null }?.let { stringResource(R.string.talk_row_name, it) },
                    ).joinToString(", ").ifEmpty { null },
                )
            SettingsGroup.APP ->
                HomeRow(group, stringResource(appearanceThemeLabelRes(theme)) + ", " + backupLine(backupAt).replaceFirstChar { it.lowercase() })
            else -> HomeRow(group, stringResource(R.string.about_version, BuildConfig.VERSION_NAME))
        }
    }
}

/** Takes the user to where [issue] is put right. */
private fun fixHealth(
    context: Context,
    health: HealthInputs,
    issue: HealthIssue,
    openPage: (SettingsPage) -> Unit,
) {
    fun go(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    when (val fix = healthFix(issue, health.shizuku)) {
        is HealthFix.Page -> openPage(fix.page)
        HealthFix.ShizukuPermission -> ShizukuShell.requestPermission()
        HealthFix.OpenShizuku ->
            SetupLinks.SHIZUKU_PACKAGES
                .firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
                ?.let { go(it) }
        is HealthFix.Url -> go(Intent(Intent.ACTION_VIEW, Uri.parse(fix.url)))
        HealthFix.AccessibilitySettings -> go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        HealthFix.NotificationAccess -> go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        HealthFix.BatteryExemption ->
            startFirstSpec(context, batteryExemptionSpecs(context.packageName))
    }
}

/** A page's content: the former accordion sections, unchanged, each in a card under its caption. */
@Composable
private fun SettingsPageBody(
    app: ClaventApp,
    page: SettingsPage,
    onNavigate: (Destination) -> Unit,
    resumed: Int,
) {
    val context = LocalContext.current
    when (page) {
        SettingsPage.LIMITS -> LimitsPage(app)

        SettingsPage.MODELS -> {
            DshModelServices(app, resumed)
            val nav = LocalSettingsNav.current
            if (nav.providerId == null && nav.part == null) {
                PlainDoor(stringResource(R.string.page_links), stringResource(R.string.links_door)) { nav.open(SettingsPage.LINKS) }
                PlainDoor(stringResource(R.string.settings_usage), last = true) { nav.open(SettingsPage.USAGE) }
            }
        }

        SettingsPage.DECISION -> DecisionSection(app)

        SettingsPage.SUBAGENT_TEMPLATES ->
            SubagentTemplatesPage()

        SettingsPage.USAGE -> UsageRoute(app, resumed)

        SettingsPage.GAPS -> GapsPage(app, resumed)

        SettingsPage.OWN_TOOLS -> OwnToolsPage(app, resumed)
        SettingsPage.EXAM -> ExamPage(app)
        SettingsPage.ACCOUNTS -> AccountsPage(app)
        SettingsPage.MAIL -> MailPage(app)
        SettingsPage.GITHUB -> GithubPage(app)

        SettingsPage.PHONE_CONTROL ->
            PhoneControlPage(app, onNavigate, resumed)

        SettingsPage.PROACTIVE -> ProactivePage(app)
        SettingsPage.GOALS -> GoalSettingsPage(app)
        SettingsPage.MCP_SKILLS -> McpSkillsPage(app, onNavigate, resumed)

        SettingsPage.TELL -> TellPage(app, resumed)

        SettingsPage.LINKS -> {
            val health = rememberHealthInputs(resumed)
            val openPage = LocalOpenSettingsPage.current
            LinksPage(app, health, onFix = { fixHealth(context, health, it, openPage) }, onPage = openPage)
        }

        SettingsPage.NOTEBOOK ->
            NotebookPage(app, resumed, LocalOpenSettingsPage.current)

        SettingsPage.APPEARANCE -> {
            AppearancePage(app)
            val nav = LocalSettingsNav.current
            PlainDoor(stringResource(R.string.nav_country), Home.now.name(Locale.getDefault())) { onNavigate(Destination.COUNTRY) }
            PlainDoor(stringResource(R.string.set_about), stringResource(R.string.about_version, BuildConfig.VERSION_NAME), last = true) {
                nav.open(SettingsPage.ABOUT)
            }
        }

        SettingsPage.NOTIFICATIONS ->
            NotificationsPage(app, resumed)

        SettingsPage.CONVERSATION ->
            ConversationPage(app)

        SettingsPage.APP_ACCESS ->
            AppAccessPage(app)

        SettingsPage.APPROVALS ->
            approvalGrantsPage(app, resumed)

        SettingsPage.FUTURES ->
            VadeliGate(app) { FuturesSettingsSection(app, LocalSettingsNav.current.part, LocalSettingsNav.current::openPart) }

        SettingsPage.BUDGET -> BudgetSwitches(app.mainMoneyPrefs, onChange = app.budgetDesk::changed)
        SettingsPage.HEALTH -> HealthSwitches(app.healthPrefs)
        SettingsPage.SPORTS -> SportsPage(app.sports)

        SettingsPage.SECURITY ->
            SecurityApprovalsPage(app, resumed)

        SettingsPage.BACKUP -> backupPage()

        SettingsPage.EXPORT ->
            ExportCentrePage(app)

        SettingsPage.API_KEYS ->
            ApiKeysPage(app, resumed)

        SettingsPage.ABOUT -> {
            val openPage = LocalOpenSettingsPage.current
            AboutPage(app, onNavigate) { openPage(it) }
        }

        SettingsPage.RELEASE_NOTES ->
            ReleaseNotesPage()

        SettingsPage.LICENSES ->
            LicensesPage()

        SettingsPage.PRIVACY ->
            PrivacyPage(app, onNavigate)

        SettingsPage.FEEDBACK ->
            FeedbackPage()

        SettingsPage.COFFEE ->
            CoffeePage(app)
        // These have screens of their own (openSettingsPage); nothing to show here.
        SettingsPage.AUTOMATION,
        SettingsPage.MINI_APPS,
        SettingsPage.MEMORY,
        SettingsPage.DIAGNOSTICS,
        SettingsPage.PC,
        -> Unit

        SettingsPage.WHAT_DID_I_DO ->
            ReachPage(resumed)

        SettingsPage.ARCHIVE_SEARCH ->
            ArchiveSearchPage(app, onNavigate)

        SettingsPage.AGENT_LIMITS ->
            AgentLimitsPage(app)
    }
}

@Composable
fun rememberResumeCount(): Int {
    var count by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) count++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return count
}

/** Settings > Budget (user decisions 2026-12-06): "hide amounts" masks the main amounts. */
@Composable
private fun BudgetSwitches(
    prefs: MainMoneyPrefs,
    onChange: () -> Unit,
) {
    val hidden by prefs.hideAmounts.collectAsState()
    PlainSwitch(stringResource(R.string.mm_hide_title), stringResource(R.string.mm_hide_body), hidden, last = true) {
        prefs.setHideAmounts(it)
        onChange()
    }
}

/** Settings > Health (ADR-0045): each measurement in one line that says how it is kept; under it "track" and "Clavent saves without asking". */
@Composable
private fun HealthSwitches(prefs: HealthPrefs) {
    val version by prefs.version.collectAsState()
    PageNote(stringResource(R.string.settings_health_intro))
    val metrics = HealthMetric.entries
    Column {
        metrics.forEach { m ->
            val tracked = remember(version) { prefs.tracked(m) }
            val auto = remember(version) { prefs.auto(m) }
            PlainFold(
                stringResource(HEALTH_METRIC_LABELS.getValue(m)),
                stringResource(
                    when {
                        !tracked -> R.string.health_keep_off
                        auto -> R.string.health_keep_auto
                        else -> R.string.health_keep_ask
                    },
                ),
                last = m == metrics.last(),
            ) {
                val limited = tracked && m in LIMIT_METRICS
                val asks = tracked && m == HealthMetric.WATER
                PlainSwitch(stringResource(R.string.settings_health_track), null, tracked, last = !tracked) { prefs.setTracked(m, it) }
                if (tracked) PlainSwitch(stringResource(R.string.settings_health_auto), null, auto, last = !limited && !asks) { prefs.setAuto(m, it) }
                if (asks) {
                    PlainSwitch(
                        stringResource(R.string.settings_water_ask),
                        stringResource(R.string.settings_water_ask_desc),
                        remember(version) { prefs.waterAsk() },
                        last = true,
                    ) { prefs.setWaterAsk(it) }
                }
                if (limited) HealthLimitFields(prefs, m)
            }
        }
    }
}
