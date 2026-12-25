package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.proactive.ProactiveBudget
import dev.clavent.proactive.ProactiveEngine
import dev.clavent.proactive.ProactiveText
import dev.clavent.proactive.Watchers
import dev.clavent.ui.theme.searchAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.clavent.proactive.R as PR

/** Neye bakarım (İş 6, spec 2026-11-28-proactive-design §5.7): the apps and areas it looks at; how often and what it makes of them behind two rows. */
@Composable
fun ProactivePage(app: ClaventApp) {
    val s = app.settings
    val enabled by s.proactiveEnabled.collectAsState()
    val sources by s.proactiveSources.collectAsState()
    val limit by s.proactiveNotifyLimit.collectAsState()
    val decision by s.decision.collectAsState()
    val tasks by app.tasks.tasks.collectAsState()
    var mutedVersion by remember { mutableIntStateOf(0) }
    val muted = remember(mutedVersion) { app.proactiveFeed.muted().sorted() }
    val context = LocalContext.current
    val text = remember { ProactiveText { id, a -> context.getString(id, *a.toTypedArray()) } }

    val apps by s.proactiveApps.collectAsState()
    val cap by s.proactiveDailyRequests.collectAsState()
    // E6: switching on goes through the consent sheet; off is immediate.
    var consent by remember { mutableStateOf<Boolean?>(null) }
    consent?.let { turningOn -> ProactiveConsentSheet(app, turningOn) { consent = null } }

    val nav = LocalSettingsNav.current
    if (nav.part == null) {
        Column {
            WatchSaid(enabled, apps.orEmpty().size, onToggle = { if (enabled) s.setProactiveEnabled(false) else consent = true }) { consent = false }
            // On but no app chosen: nothing would ever come in, so the page says that instead.
            MoneyText(stringResource(if (enabled && apps.isNullOrEmpty()) PR.string.proactive_apps_none else PR.string.proactive_enabled_desc))
            if (enabled) {
                ProactiveAreas(
                    app,
                    stringResource(if (decision.enabled) PR.string.proactive_consent_where_model else PR.string.proactive_consent_where_local),
                )
            }
            PlainDoor(stringResource(R.string.tell_part_often), stringResource(R.string.tell_part_often_text)) { nav.openPart(SettingsPart.WATCH_OFTEN) }
            PlainDoor(stringResource(R.string.tell_part_cards), stringResource(R.string.tell_part_cards_text), last = true) { nav.openPart(SettingsPart.WATCH_CARDS) }
        }
        return
    }
    if (nav.part == SettingsPart.WATCH_OFTEN) {
        Column {
            ProactiveWakes(app, enabled)
            PlainSlider(
                stringResource(PR.string.proactive_requests_cap),
                cap,
                ProactiveBudget.RANGE,
                step = REQUEST_STEP,
                note = stringResource(PR.string.proactive_requests_today, remember(enabled, cap) { s.proactiveRequestsToday() }, cap),
                enabled = enabled,
                onValue = s::setProactiveDailyRequests,
            )
            PlainSlider(
                stringResource(PR.string.proactive_limit),
                limit,
                0..ProactiveEngine.MAX_LIMIT,
                enabled = enabled,
                last = true,
                onValue = s::setProactiveNotifyLimit,
            )
            if (enabled) ProactiveToday(app)
        }
        return
    }
    Column {
        PlainSection(stringResource(PR.string.proactive_cards)) {
            PlainSwitch(
                stringResource(PR.string.proactive_source_campaigns),
                if (decision.enabled) null else stringResource(PR.string.proactive_campaigns_need_model),
                ProactiveEngine.SOURCE_CAMPAIGNS in sources,
                enabled = enabled,
                last = true,
            ) { s.setProactiveSource(ProactiveEngine.SOURCE_CAMPAIGNS, it) }
        }
        ProactiveWatchers(app, enabled)
        if (muted.isNotEmpty()) {
            PlainSection(stringResource(PR.string.proactive_muted)) {
                muted.forEachIndexed { i, kind ->
                    PlainLine(
                        tasks.firstOrNull { "task:${it.id}" == kind }?.name ?: text.notificationLine(kind),
                        action = stringResource(PR.string.proactive_unmute),
                        last = i == muted.lastIndex,
                    ) {
                        app.proactiveFeed.unmute(kind)
                        mutedVersion++
                    }
                }
            }
        }
    }
}

/** Whether the helper speaks up on its own, and whose notifications it reads for that. */
@Composable
internal fun WatchSaid(
    enabled: Boolean,
    apps: Int,
    onToggle: () -> Unit,
    onApps: () -> Unit,
) = PageSaid(
    listOfNotNull(
        watchSaid(enabled, onToggle),
        when {
            !enabled -> null
            apps == 0 -> said(stringResource(R.string.talk_no_apps), stringResource(R.string.talk_word_no_apps), onApps)
            else -> said(stringResource(R.string.talk_apps), pluralStringResource(R.plurals.talk_word_apps, apps, apps), onApps)
        },
    ),
    Modifier.searchAnchor(stringResource(PR.string.proactive_enabled)),
)

/** Whether the helper speaks up on its own, as one sentence. */
@Composable
internal fun watchSaid(
    enabled: Boolean,
    onToggle: () -> Unit,
): Said =
    if (enabled) {
        said(stringResource(R.string.talk_watch), stringResource(R.string.talk_word_watch), onToggle)
    } else {
        said(stringResource(R.string.talk_watch_off), stringResource(R.string.talk_word_watch_off), onToggle)
    }

/** The two ready-made daily watchers. */
@Composable
private fun ProactiveWatchers(
    app: ClaventApp,
    enabled: Boolean,
) {
    val tasks by app.tasks.tasks.collectAsState()
    // The stocks in the portfolio, not a typed list (user decision 2026-11-29).
    val held by produceState(emptyList<String>()) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    Watchers.heldStocks(
                        app.invest.view().classes.flatMap { it.assets }.map { Triple(it.asset.cls, it.asset.symbol, it.holding.quantity) },
                    )
                }.getOrDefault(emptyList())
            }
    }
    val earnings = tasks.any { it.id == Watchers.EARNINGS_ID }
    // An earnings watcher saved with the old typed list is rewritten to read the portfolio.
    LaunchedEffect(earnings) {
        if (earnings && tasks.first { it.id == Watchers.EARNINGS_ID }.prompt != Watchers.earnings().prompt) {
            app.tasks.upsert(tasks.first { it.id == Watchers.EARNINGS_ID }.copy(prompt = Watchers.earnings().prompt, condition = Watchers.earnings().condition))
        }
    }
    PlainSection(stringResource(PR.string.proactive_watchers), stringResource(PR.string.proactive_earnings_other_hint)) {
        PlainSwitch(stringResource(PR.string.proactive_watch_trends), null, tasks.any { it.id == Watchers.TRENDS_ID }, enabled = enabled) { on ->
            if (on) app.tasks.upsert(Watchers.trends()) else app.tasks.delete(Watchers.TRENDS_ID)
        }
        PlainSwitch(
            stringResource(PR.string.proactive_watch_earnings),
            if (held.isEmpty()) {
                stringResource(PR.string.proactive_earnings_none)
            } else {
                stringResource(PR.string.proactive_earnings_from_portfolio, held.joinToString(", "))
            },
            earnings,
            enabled = enabled && (held.isNotEmpty() || earnings),
            last = true,
        ) { on ->
            if (on) app.tasks.upsert(Watchers.earnings()) else app.tasks.delete(Watchers.EARNINGS_ID)
        }
    }
}

/** The request limit moves in these steps. */
private const val REQUEST_STEP = 25
