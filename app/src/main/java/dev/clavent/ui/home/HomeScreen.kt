package dev.clavent.ui.home

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.DayPart
import dev.clavent.assistant.LearnEvent
import dev.clavent.assistant.Suggestion
import dev.clavent.assistant.SuggestionKind
import dev.clavent.assistant.dayPart
import dev.clavent.automation.TaskOrigin
import dev.clavent.budget.ui.rememberPortfolio
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.invest.InvestFormat
import dev.clavent.proactive.HabitDrafts
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.ui.chat.DayFacts
import dev.clavent.ui.chat.HomeCards
import dev.clavent.ui.chat.UniverseArea
import dev.clavent.ui.chat.attentionCards
import dev.clavent.ui.chat.content
import dev.clavent.ui.chat.displayResultText
import dev.clavent.ui.chat.rememberCalendarAsk
import dev.clavent.ui.chat.rememberCardOpener
import dev.clavent.ui.chat.rememberSaying
import dev.clavent.ui.chat.threadTimeline
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date

private const val REFRESH_MS = 60_000L
private const val CONTEXT_WAIT_MS = 800L

/** Today's appointments and the written summary: read first, they are the page's opening sentence. */
private data class HomeToday(
    val now: ZonedDateTime,
    val events: List<CalEvent>?,
    val digest: TodayDigestCard?,
)

internal data class HomeNow(
    val now: ZonedDateTime,
    val state: DayState,
    val mine: List<DayMark>,
    val work: DayWork,
    val overlap: String?,
    val tasks: Int,
    val areas: AreaReads,
    val digest: TodayDigestCard?,
)

private fun readToday(app: ClaventApp): HomeToday {
    val now = ZonedDateTime.now()
    return HomeToday(
        now,
        runCatching { todayEvents(app, now.toLocalDate(), now.zone) }.getOrNull(),
        if (app.mainMoneyPrefs.hideAmounts.value) null else todayDigestFor(app, app, now.toLocalDate()),
    )
}

/** Blocking reads: budget file, exchange journal, health records. A store that fails leaves its part out. */
private suspend fun readAreas(app: ClaventApp): AreaReads {
    val now = ZonedDateTime.now()
    val millis = now.toInstant().toEpochMilli()
    val health = runCatching { HealthToday.read(app.health, app.healthPrefs, millis) }.getOrDefault(emptyList())

    fun total(metric: HealthMetric): Double? =
        health.firstOrNull { it.metric == metric }?.week
            ?.takeIf { week -> week.any { Instant.ofEpochMilli(it.takenAt).atZone(now.zone).toLocalDate() == now.toLocalDate() } }
            ?.let { HealthToday.todayTotal(it, millis, now.zone) }
    val positions =
        runCatching {
            if (app.futuresSettings.hasCredentials()) {
                // A running scan holds the account; the other areas do not wait for it.
                val account = withTimeout(CONTEXT_WAIT_MS) { app.futures.client.contextId() }
                app.futures.store.positions().filter { it.contextId == account }
            } else {
                null
            }
        }.getOrNull()
    return AreaReads(
        day = DayFacts.read(app),
        positions = positions,
        waterMl = total(HealthMetric.WATER),
        steps = total(HealthMetric.STEPS),
        games = runCatching { app.sports.known() }.getOrDefault(emptyList()),
        sportOn = app.sports.prefs::enabled,
        followed = app.sports.favorites().map { it.id }.toSet(),
        lists = runCatching { app.checklists.all() }.getOrDefault(emptyList()),
        memories = runCatching { app.userMemory.all().size }.getOrDefault(0),
    )
}

private fun <T> everyMinute(read: suspend () -> T): Flow<T> =
    flow {
        while (true) {
            emit(read())
            delay(REFRESH_MS)
        }
    }

/** Null until the calendar was looked at. The areas may take longer (another reader can hold the exchange account), so the page does not wait for them. */
@Composable
internal fun rememberHome(app: ClaventApp): HomeNow? {
    val resumed = rememberResumeCount()
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val home by produceState<HomeNow?>(null, lifecycle, resumed, hidden) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val today = everyMinute { readToday(app) }
            val areas = everyMinute { readAreas(app) }.onStart { emit(value?.areas ?: AreaReads()) }
            combine(today, areas, app.tasks.tasks, app.tasks.runHistory, app.settings.agentJobsEnabled) { t, a, tasks, runs, jobs ->
                val on = tasks.filter { jobs || !TaskOrigin.isAgent(it) }
                HomeNow(
                    t.now,
                    dayState(t.events, on, t.now),
                    dayLane(t.events, on, t.now),
                    dayWork(threadTimeline(on, runs, t.now.toLocalDateTime(), t.now.zone), t.now.zone),
                    reminderOverlap(t.events, on, t.now),
                    on.count { it.enabled },
                    a,
                    t.digest,
                )
            }.flowOn(Dispatchers.IO).collect { value = it }
        }
    }
    return home
}

/** The page with today's records behind it. [ideas] stand where nothing has happened yet and nothing is asked. */
@Composable
internal fun HomeScreen(
    app: ClaventApp,
    home: HomeNow,
    userName: String,
    onNavigate: (Destination) -> Unit,
    onSetUp: () -> Unit,
    onMap: () -> Unit,
    ideas: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val passes = remember { PassedAsks(settings) }
    var passed by remember { mutableStateOf(passes.all().toSet()) }
    var on by remember { mutableStateOf(HomeCards.decode(settings.getString(HomeCards.KEY, null))) }
    var editing by remember { mutableStateOf(false) }
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val suggestions by app.suggestions.suggestions.collectAsState()
    val shown = suggestions.map { it to content(it) }
    val habit = rememberHabit(app)
    val goals by app.goals.goals.store.state.collectAsState()
    val hint = rememberSaying(app, hidden)
    val day = home.now.toLocalDate()
    val midnight = day.atStartOfDay(home.now.zone).toInstant().toEpochMilli()
    val openCard = rememberCardOpener(onNavigate)
    val waiting = attentionCards(app).filter { it.pending || it.time >= midnight }.map { it.copy(body = displayResultText(it.body)) }
    val asks =
        homeAsks(
            context.resources,
            AskSources(waiting, goals.goals, habit, home.overlap, day.toString(), shown.map { (s, c) -> AskedSuggestion(s.id, c.text, c.action) }, hint),
            passed,
        )
    val first = firstAsk(asks)

    fun suggestion(ask: HomeAsk) = shown.firstOrNull { "sugg:" + it.first.id == ask.id }
    LaunchedEffect(first?.id) { first?.let(::suggestion)?.let { app.suggestions.learn(it.first, LearnEvent.SHOWN) } }
    val clock: (LocalTime) -> String = remember(context) { { DateFormat.getTimeFormat(context).let { f -> f.format(Date.from(it.atDate(day).atZone(ZoneId.systemDefault()).toInstant())) } } }
    val act =
        HomePageActions(
            calendar = { openCalendar(context) },
            seeCalendar = rememberCalendarAsk(),
            jobs = { onNavigate(Destination.AUTOMATION) },
            area = { key -> openArea(context, key, onNavigate) },
            edit = { editing = true },
            map = onMap,
            yes = { ask ->
                when (ask.kind) {
                    AskKind.WAITING -> waiting.firstOrNull { "wait:" + it.id == ask.id }?.let(openCard)
                    AskKind.GOAL -> onNavigate(Destination.GOALS)
                    AskKind.HABIT ->
                        habit?.let {
                            setUpHabit(app, it)
                            onNavigate(Destination.AUTOMATION)
                        }
                    AskKind.OVERLAP -> onNavigate(Destination.AUTOMATION)
                    AskKind.SUGGESTION -> suggestion(ask)?.let { (s, c) -> take(app, s, c.prompt, onSetUp) }
                    AskKind.HINT -> onNavigate(Destination.PROACTIVE)
                }
            },
            no = { ask ->
                when (ask.kind) {
                    AskKind.HABIT -> habit?.let { putOffHabit(app, it) }
                    AskKind.SUGGESTION -> suggestion(ask)?.let { app.suggestions.dismiss(it.first.id) }
                    else -> passed = passes.add(ask.id).toSet()
                }
            },
            never = { habit?.let { refuseHabit(app, it) } },
            clock = clock,
        )
    HomePageView(
        HomeUi(home.now.toLocalTime(), greeting(home.now.toLocalTime(), userName), home.state, home.mine, home.work, asks, home.digest, areas(app, home, on, hidden, clock)),
        act,
    ) { if (first == null && home.work.marks.isEmpty() && home.mine.isEmpty()) ideas() }
    if (editing) {
        EditAreas(
            on,
            { key ->
                on = HomeCards.toggle(on, key)
                settings.edit().putString(HomeCards.KEY, HomeCards.encode(on)).apply()
            },
        ) { editing = false }
    }
}

@Composable
private fun rememberHabit(app: ClaventApp): TodayHabitCard? {
    val cards by app.proactiveFeed.cards.collectAsState()
    val habit by produceState<TodayHabitCard?>(null, cards) { value = withContext(Dispatchers.IO) { todayHabitFor(app) } }
    return habit?.takeIf { h -> cards.any { it.id == h.cardId } }
}

@Composable
internal fun greeting(
    now: LocalTime,
    userName: String,
): String {
    val hello =
        stringResource(
            when (dayPart(now.hour)) {
                DayPart.MORNING -> R.string.greet_morning
                DayPart.AFTERNOON -> R.string.greet_afternoon
                DayPart.EVENING -> R.string.greet_evening
                DayPart.NIGHT -> R.string.greet_night
            },
        )
    return if (userName.isBlank()) hello else stringResource(R.string.greet_named, hello, userName.trim())
}

/** An area's name and where a tap leads; the calendar is another app. */
internal class AreaPlace(
    val name: Int,
    val to: Destination?,
    val icon: ImageVector,
    val hue: AreaHue,
)

internal val AREA_PLACES =
    mapOf(
        "budget" to AreaPlace(R.string.nav_budget, Destination.BUDGET, CpIcons.Wallet, AreaHue.VIOLET),
        "futures" to AreaPlace(R.string.nav_futures, Destination.FUTURES, CpIcons.Candles, AreaHue.GREEN),
        "health" to AreaPlace(R.string.settings_health, Destination.HEALTH, CpIcons.Heart, AreaHue.PINK),
        "sports" to AreaPlace(R.string.sports_title, Destination.SPORTS, CpIcons.Ball, AreaHue.AMBER),
        "goals" to AreaPlace(R.string.goals_title, Destination.GOALS, CpIcons.ListChecks, AreaHue.GREEN),
        "tasks" to AreaPlace(R.string.tile_tasks, Destination.AUTOMATION, CpIcons.Clock, AreaHue.BLUE),
        "lists" to AreaPlace(R.string.tile_lists, Destination.CHECKLISTS, CpIcons.List, AreaHue.VIOLET),
        "memory" to AreaPlace(R.string.nav_memory, Destination.MEMORY, CpIcons.Notebook, AreaHue.BLUE),
        "invest" to AreaPlace(R.string.home_card_invest, Destination.INVEST, CpIcons.Chart, AreaHue.BLUE),
        "calendar" to AreaPlace(R.string.home_card_calendar, null, CpIcons.Calendar, AreaHue.AMBER),
        "notifications" to AreaPlace(dev.clavent.proactive.R.string.proactive_title, Destination.PROACTIVE, CpIcons.Bell, AreaHue.PINK),
        "miniapps" to AreaPlace(R.string.apps_title, Destination.APPS, CpIcons.Layers, AreaHue.GREEN),
        "opportunity" to AreaPlace(R.string.opp_title, Destination.OPPORTUNITY, CpIcons.Bulb, AreaHue.AMBER),
        "social" to AreaPlace(R.string.sm_title, Destination.SOCIAL, CpIcons.Share, AreaHue.PINK),
        // No page of their own: what was done there stands in the record.
        "travel" to AreaPlace(R.string.areas_travel, Destination.LEDGER, CpIcons.Notebook, AreaHue.BLUE),
        "shopping" to AreaPlace(R.string.work_area_shopping, Destination.LEDGER, CpIcons.Notebook, AreaHue.GREEN),
        "news" to AreaPlace(R.string.work_area_news, Destination.LEDGER, CpIcons.Notebook, AreaHue.AMBER),
        "research" to AreaPlace(R.string.areas_research, Destination.LEDGER, CpIcons.Notebook, AreaHue.VIOLET),
        "mail" to AreaPlace(R.string.areas_mail, Destination.LEDGER, CpIcons.Notebook, AreaHue.BLUE),
        "docs" to AreaPlace(R.string.areas_docs, Destination.LEDGER, CpIcons.Notebook, AreaHue.VIOLET),
        "code" to AreaPlace(R.string.areas_code, Destination.LEDGER, CpIcons.Notebook, AreaHue.GREEN),
        "browser" to AreaPlace(R.string.work_area_browser, Destination.LEDGER, CpIcons.Notebook, AreaHue.BLUE),
        "habits" to AreaPlace(R.string.work_area_habits, Destination.PROACTIVE, CpIcons.Bell, AreaHue.PINK),
        "archive" to AreaPlace(R.string.work_area_archive, Destination.MEMORY, CpIcons.Notebook, AreaHue.AMBER),
    )

@Composable
private fun areas(
    app: ClaventApp,
    home: HomeNow,
    on: Set<String>,
    hidden: Boolean,
    clock: (LocalTime) -> String,
): List<HomeArea> {
    val res = LocalContext.current.resources
    val cards by app.proactiveFeed.cards.collectAsState()
    val doc by app.goals.goals.store.state.collectAsState()
    val readings by app.goals.readings.collectAsState()
    val resumed = rememberResumeCount()
    LaunchedEffect(resumed) { app.goals.refresh() }
    val corner by app.opportunity.corner.store.state.collectAsState()
    val posts by app.social.posts.collectAsState()
    if ("opportunity" in on) LaunchedEffect(Unit) { app.opportunity.open() }
    val portfolio by rememberPortfolio(app)
    val invested = portfolio?.takeIf { !hidden && it.classes.isNotEmpty() }?.let { InvestFormat.tl(it.totalTry) }
    val facts = HomeFacts(res, hidden, home.now.zone, clock)
    val r = home.areas
    return HomeCards.visible(on).map { key ->
        HomeArea(
            key,
            stringResource(AREA_PLACES.getValue(key).name),
            when (key) {
                "budget" -> facts.budget(r.day)
                "futures" -> facts.futures(r.positions)
                "health" -> facts.health(r)
                "sports" -> facts.sports(r)
                "goals" -> facts.goals(doc.goals, readings, home.now.toLocalDate())
                "tasks" -> facts.tasks(home.work, home.tasks)
                "lists" -> facts.lists(r.lists)
                "memory" -> facts.memory(r.memories)
                "invest" -> invested
                "opportunity" -> facts.opportunity(corner)
                "social" -> facts.social(posts.posts)
                "notifications" -> facts.unseen(cards.count { !it.seen })
                else -> null
            },
        )
    }
}

internal fun openArea(
    context: Context,
    key: String,
    navigate: (Destination) -> Unit,
) = AREA_PLACES.getValue(key).to?.let(navigate) ?: openCalendar(context)

/** What the areas have to say today, for the menu: the day page's own words. An area with nothing recorded is left out. */
@Composable
internal fun rememberAreaLines(
    app: ClaventApp,
    open: Boolean,
): Map<String, String> {
    val context = LocalContext.current
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val doc by app.goals.goals.store.state.collectAsState()
    val readings by app.goals.readings.collectAsState()
    val tasks by app.tasks.tasks.collectAsState()
    val corner by app.opportunity.corner.store.state.collectAsState()
    val posts by app.social.posts.collectAsState()
    val reads by produceState(AreaReads(), open) {
        if (open) {
            value = withContext(Dispatchers.IO) { readAreas(app) }
            app.goals.refresh()
        }
    }
    val now = ZonedDateTime.now()
    val facts = HomeFacts(context.resources, hidden, now.zone) { t -> DateFormat.getTimeFormat(context).format(Date.from(t.atDate(now.toLocalDate()).atZone(now.zone).toInstant())) }
    return listOf(
        "budget" to facts.budget(reads.day),
        "futures" to facts.futures(reads.positions),
        "health" to facts.health(reads),
        "sports" to facts.sports(reads),
        "goals" to facts.goals(doc.goals, readings, now.toLocalDate()),
        "tasks" to tasks.count { it.enabled }.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.day_task_count, it, it) },
        "lists" to facts.lists(reads.lists),
        "memory" to facts.memory(reads.memories),
        "opportunity" to facts.opportunity(corner),
        "social" to facts.social(posts.posts),
    ).mapNotNull { (key, line) -> line?.let { key to it } }.toMap()
}

@Composable
internal fun areaName(key: String): String = stringResource(AREA_PLACES.getValue(key).name)

/** The chosen areas that stand around the face: the same first ones the day page shows. */
@Composable
internal fun universeAreas(): List<UniverseArea> {
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    val on = remember { HomeCards.decode(settings.getString(HomeCards.KEY, null)) }
    return homeAreas(on).map { key -> AREA_PLACES.getValue(key).let { UniverseArea(key, stringResource(it.name), it.icon, it.hue) } }
}

internal fun openCalendar(context: Context) {
    runCatching {
        context.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** The first-automation card opens the task editor filled in; every other one is said to the agent. */
private fun take(
    app: ClaventApp,
    s: Suggestion,
    prompt: String,
    onSetUp: () -> Unit,
) {
    app.suggestions.learn(s, LearnEvent.USED)
    if (s is Suggestion.Rule && s.kind == SuggestionKind.FIRST_AUTOMATION) onSetUp() else app.chat.send(prompt)
}

/** The draft goes to the editor (nothing is created); the pattern counts as accepted. */
private fun setUpHabit(
    app: ClaventApp,
    card: TodayHabitCard,
) {
    HabitDrafts.taskFromAction(HabitDrafts.ACTION_PREFIX + card.draftJson)?.let { app.automationDraft.offer(it) }
    app.habits.accept(card.patternKey)
    runCatching { app.proactiveFeed.dismiss(card.cardId) }
}

private fun putOffHabit(
    app: ClaventApp,
    card: TodayHabitCard,
) {
    app.habits.snooze(card.patternKey)
    runCatching { app.proactiveFeed.dismiss(card.cardId) }
}

private fun refuseHabit(
    app: ClaventApp,
    card: TodayHabitCard,
) {
    app.habits.never(card.patternKey)
    runCatching { app.proactiveFeed.mute(card.kind) }
    runCatching { app.proactiveFeed.dismiss(card.cardId) }
}

@Composable
private fun EditAreas(
    on: Set<String>,
    toggle: (String) -> Unit,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.home_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.home_edit_max, HomeCards.MAX), Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                HomeCards.ALL.forEach { key ->
                    Row(
                        Modifier.fillMaxWidth().toggleable(key in on, role = Role.Checkbox) { toggle(key) }.heightIn(min = Space.touch),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(AREA_PLACES.getValue(key).name), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (key in on) Icon(CpIcons.Check, null, Modifier.size(20.dp), tint = Cp.colors.accentText)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.home_edit_done)) } },
    )
}
