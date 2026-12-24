package dev.clavent.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.futures.FuturesEnv
import dev.clavent.settings.AppSettings
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.ui.futures.FuturesSettingsSection
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.HomeRow
import dev.clavent.ui.settings.PlainFold
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.settings.SettingsGroup
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SettingsTrouble
import dev.clavent.ui.settings.cannotRes
import dev.clavent.ui.settings.mainPage
import dev.clavent.ui.settings.onBackKey
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.Space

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
    androidx.activity.compose.BackHandler(enabled = !nav.atHome) {
        (nav.onBackKey(Destination.CHAT) as? dev.clavent.ui.settings.SettingsBack.Go)?.let { onNavigate(it.to) }
    }
    if (page == null) {
        SettingsHome(app, nav, onNavigate, resumed)
    } else {
        dev.clavent.ui.theme.PageScaffold(scrollable = nav.providerId == null, scroll = nav.scroll) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                // E8: a search result's row scrolls into view and flashes (searchAnchor).
                androidx.compose.runtime.CompositionLocalProvider(
                    dev.clavent.ui.theme.LocalSettingsFocus provides nav.focus,
                    dev.clavent.ui.settings.LocalSettingsNav provides nav,
                    dev.clavent.ui.settings.LocalOpenSettingsPage provides { p -> openSettingsPage(nav, onNavigate, p) },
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
    val health = dev.clavent.ui.settings.rememberHealthInputs(resumed).copy(engineReady = !app.dshEngine.crashGuard.isTripped())
    val heldSince by app.hold.since.collectAsState()
    val res = context.resources
    val locale = res.configuration.locales[0]
    val hits = remember(query, locale) { dev.clavent.ui.settings.searchSettings(query, res::getString, locale) }
    val live = remember(app) { dev.clavent.ui.settings.liveSettings(app) }
    val open = { page: SettingsPage -> openSettingsPage(nav, onNavigate, page) }
    val found: (@Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = {
        dev.clavent.ui.settings.SettingsFound(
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
                    if (nav.current == h.page) nav.open(h.page, context.getString(item), part = dev.clavent.ui.settings.SETTINGS_PART_ITEMS[item])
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
    dev.clavent.ui.theme.PageScaffold(scroll = nav.scroll) {
        dev.clavent.ui.settings.SettingsHomeView(
            ui = dev.clavent.ui.settings.SettingsHomeUi(trouble, homeRows(app, health, resumed), heldSince != null),
            acts =
                dev.clavent.ui.settings.SettingsHomeActs(
                    subject = { open(it.mainPage()) },
                    area = open,
                    pause = { if (it) app.hold.hold() else app.hold.release() },
                ),
            found = found.takeIf { query.isNotBlank() },
        ) {
            dev.clavent.ui.settings.StitchSearchField(query, { query = it })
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
    val way = dev.clavent.settings.Health.top(health)?.let { issue -> dev.clavent.ui.settings.Way.entries.first { it.issue == issue } }
    if (way != null) {
        return SettingsTrouble(
            dev.clavent.ui.settings.cutSentence(way, health),
            stringResource(R.string.links_cannot, stringResource(way.cannotRes())),
            dev.clavent.ui.settings.fixLabel(way, health.shizuku),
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
    val rules by dev.clavent.policy.AppAccessStore.shared(context).rules.collectAsState()
    val style by app.settings.personality.collectAsState()
    val name by app.settings.userName.collectAsState()
    val theme by app.settings.theme.collectAsState()
    val backupAt by app.settings.lastBackupAt.collectAsState()
    val quiet = dev.clavent.ui.settings.rememberQuietNight(resumed).value
    val allowed = remember(resumed) { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val cut = dev.clavent.ui.settings.cutWays(health).size
    return dev.clavent.ui.settings.HOME_SUBJECTS.map { group ->
        when (group) {
            SettingsGroup.MODEL -> HomeRow(group, model.ifBlank { null })
            SettingsGroup.ASK ->
                HomeRow(
                    group,
                    stringResource(
                        when (dev.clavent.ui.settings.approvalModeIndex(mode, full)) {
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
            SettingsGroup.LINKS ->
                HomeRow(group, if (cut == 0) stringResource(R.string.links_say_all) else pluralStringResource(R.plurals.links_say_cut, cut, cut), warn = cut > 0)
            SettingsGroup.APP ->
                HomeRow(group, stringResource(dev.clavent.ui.settings.appearanceThemeLabelRes(theme)) + ", " + dev.clavent.ui.settings.backupLine(backupAt).replaceFirstChar { it.lowercase() })
            else -> HomeRow(group, stringResource(R.string.about_version, BuildConfig.VERSION_NAME))
        }
    }
}

/** Takes the user to where [issue] is put right. */
private fun fixHealth(
    context: android.content.Context,
    health: HealthInputs,
    issue: HealthIssue,
    openPage: (SettingsPage) -> Unit,
) {
    fun go(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    when (val fix = dev.clavent.ui.settings.healthFix(issue, health.shizuku)) {
        is dev.clavent.ui.settings.HealthFix.Page -> openPage(fix.page)
        dev.clavent.ui.settings.HealthFix.ShizukuPermission -> dev.clavent.shizuku.ShizukuShell.requestPermission()
        dev.clavent.ui.settings.HealthFix.OpenShizuku ->
            dev.clavent.setup.SetupLinks.SHIZUKU_PACKAGES
                .firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
                ?.let { go(it) }
        is dev.clavent.ui.settings.HealthFix.Url -> go(Intent(Intent.ACTION_VIEW, Uri.parse(fix.url)))
        dev.clavent.ui.settings.HealthFix.AccessibilitySettings -> go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        dev.clavent.ui.settings.HealthFix.NotificationAccess -> go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        dev.clavent.ui.settings.HealthFix.BatteryExemption ->
            dev.clavent.ui.settings.startFirstSpec(context, dev.clavent.ui.settings.batteryExemptionSpecs(context.packageName))
    }
}

/** A page's content: the former accordion sections, unchanged, each in a card under its caption. */
@Composable
private fun SettingsPageBody(
    app: ClaventApp,
    page: dev.clavent.ui.settings.SettingsPage,
    onNavigate: (dev.clavent.ui.nav.Destination) -> Unit,
    resumed: Int,
) {
    val context = LocalContext.current
    when (page) {
        dev.clavent.ui.settings.SettingsPage.MODELS -> DshModelServices(app, resumed)

        dev.clavent.ui.settings.SettingsPage.DECISION -> dev.clavent.ui.settings.DecisionSection(app)

        dev.clavent.ui.settings.SettingsPage.SUBAGENT_TEMPLATES ->
            dev.clavent.ui.settings.SubagentTemplatesPage()

        dev.clavent.ui.settings.SettingsPage.USAGE -> UsageRoute(app, resumed)

        dev.clavent.ui.settings.SettingsPage.GAPS -> dev.clavent.ui.gaps.GapsPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.OWN_TOOLS -> dev.clavent.ui.owntools.OwnToolsPage(app, resumed)
        dev.clavent.ui.settings.SettingsPage.EXAM -> dev.clavent.exam.ui.ExamPage(app)
        dev.clavent.ui.settings.SettingsPage.MAIL -> dev.clavent.ui.settings.MailPage(app)

        dev.clavent.ui.settings.SettingsPage.PHONE_CONTROL ->
            dev.clavent.ui.settings.PhoneControlPage(app, onNavigate, resumed)

        dev.clavent.ui.settings.SettingsPage.PROACTIVE -> dev.clavent.ui.settings.ProactivePage(app)
        dev.clavent.ui.settings.SettingsPage.GOALS -> dev.clavent.ui.settings.GoalSettingsPage(app)
        dev.clavent.ui.settings.SettingsPage.MCP_SKILLS -> dev.clavent.ui.settings.McpSkillsPage(app, onNavigate, resumed)

        dev.clavent.ui.settings.SettingsPage.TELL -> dev.clavent.ui.settings.TellPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.LINKS -> {
            val health = dev.clavent.ui.settings.rememberHealthInputs(resumed).copy(engineReady = !app.dshEngine.crashGuard.isTripped())
            val openPage = dev.clavent.ui.settings.LocalOpenSettingsPage.current
            dev.clavent.ui.settings.LinksPage(app, health, onFix = { fixHealth(context, health, it, openPage) }, onPage = openPage)
        }

        dev.clavent.ui.settings.SettingsPage.NOTEBOOK ->
            dev.clavent.ui.settings.NotebookPage(app, resumed, dev.clavent.ui.settings.LocalOpenSettingsPage.current)

        dev.clavent.ui.settings.SettingsPage.APPEARANCE ->
            dev.clavent.ui.settings.AppearancePage(app)

        dev.clavent.ui.settings.SettingsPage.NOTIFICATIONS ->
            dev.clavent.ui.settings.NotificationsPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.CONVERSATION ->
            dev.clavent.ui.settings.ConversationPage(app)

        dev.clavent.ui.settings.SettingsPage.APP_ACCESS ->
            dev.clavent.ui.settings.AppAccessPage(app)

        dev.clavent.ui.settings.SettingsPage.APPROVALS ->
            dev.clavent.ui.settings.approvalGrantsPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.FUTURES ->
            FuturesSettingsSection(app, dev.clavent.ui.settings.LocalSettingsNav.current.part, dev.clavent.ui.settings.LocalSettingsNav.current::openPart)

        dev.clavent.ui.settings.SettingsPage.BUDGET -> BudgetSwitches(app.mainMoneyPrefs, onChange = app::budgetChanged)
        dev.clavent.ui.settings.SettingsPage.HEALTH -> HealthSwitches(app.healthPrefs)
        dev.clavent.ui.settings.SettingsPage.SPORTS -> dev.clavent.ui.settings.SportsPage(app.sports)

        dev.clavent.ui.settings.SettingsPage.SECURITY ->
            dev.clavent.ui.settings.SecurityApprovalsPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.BACKUP -> dev.clavent.backup.backupPage()

        dev.clavent.ui.settings.SettingsPage.EXPORT ->
            dev.clavent.ui.settings.ExportCentrePage(app)

        dev.clavent.ui.settings.SettingsPage.API_KEYS ->
            dev.clavent.ui.settings.ApiKeysPage(app, resumed)

        dev.clavent.ui.settings.SettingsPage.ABOUT -> {
            val openPage = dev.clavent.ui.settings.LocalOpenSettingsPage.current
            dev.clavent.ui.settings.AboutPage(app, onNavigate) { openPage(it) }
        }

        dev.clavent.ui.settings.SettingsPage.RELEASE_NOTES ->
            dev.clavent.ui.settings.ReleaseNotesPage()

        dev.clavent.ui.settings.SettingsPage.LICENSES ->
            dev.clavent.ui.settings.LicensesPage()

        dev.clavent.ui.settings.SettingsPage.PRIVACY ->
            dev.clavent.ui.settings.PrivacyPage(app, onNavigate)

        dev.clavent.ui.settings.SettingsPage.FEEDBACK ->
            dev.clavent.ui.settings.FeedbackPage(app)

        dev.clavent.ui.settings.SettingsPage.COFFEE ->
            dev.clavent.support.CoffeePage(app)
        // These have screens of their own (openSettingsPage); nothing to show here.
        dev.clavent.ui.settings.SettingsPage.AUTOMATION,
        dev.clavent.ui.settings.SettingsPage.MINI_APPS,
        dev.clavent.ui.settings.SettingsPage.MEMORY,
        dev.clavent.ui.settings.SettingsPage.DIAGNOSTICS,
        -> Unit

        dev.clavent.ui.settings.SettingsPage.WHAT_DID_I_DO ->
            ReachPage(resumed)

        dev.clavent.ui.settings.SettingsPage.ARCHIVE_SEARCH ->
            dev.clavent.ui.search.ArchiveSearchPage(app, onNavigate)

        dev.clavent.ui.settings.SettingsPage.AGENT_LIMITS ->
            dev.clavent.ui.settings.AgentLimitsPage(app)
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
    prefs: dev.clavent.budget.db.MainMoneyPrefs,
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
private fun HealthSwitches(prefs: dev.clavent.health.HealthPrefs) {
    val version by prefs.version.collectAsState()
    PageNote(stringResource(R.string.settings_health_intro))
    val metrics = dev.clavent.health.HealthMetric.entries
    Column {
        metrics.forEach { m ->
            val tracked = remember(version) { prefs.tracked(m) }
            val auto = remember(version) { prefs.auto(m) }
            PlainFold(
                stringResource(dev.clavent.ui.settings.HEALTH_METRIC_LABELS.getValue(m)),
                stringResource(
                    when {
                        !tracked -> R.string.health_keep_off
                        auto -> R.string.health_keep_auto
                        else -> R.string.health_keep_ask
                    },
                ),
                last = m == metrics.last(),
            ) {
                val limited = tracked && m in dev.clavent.health.ui.LIMIT_METRICS
                val asks = tracked && m == dev.clavent.health.HealthMetric.WATER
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
                if (limited) dev.clavent.health.ui.HealthLimitFields(prefs, m)
            }
        }
    }
}
