package dev.clavent.health.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.Fold
import dev.clavent.health.Cuff
import dev.clavent.health.FlowItem
import dev.clavent.health.FoundNews
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.HealthToday
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.MetricDay
import dev.clavent.health.TrialState
import dev.clavent.health.WaterPlan
import dev.clavent.health.judged
import dev.clavent.signal.Usual
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.TitledSection
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.emptyState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The Health area (ADR-0045, mockup round 2 approved 2026-12-05). Slice 1: Today (values first, a tile opens the last
 * seven days and a manual entry, plus the next dose), Timeline, File (labs, medicines, reports, complaints, doctor notes,
 * the doctor summary) and Mind (stress, breathing).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val repo = app.health
    val prefs = app.healthPrefs
    val zone = remember { ZoneId.systemDefault() }
    val tick by repo.changes().collectAsState(0L)
    val version by prefs.version.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    val days by produceState<UiState<List<MetricDay>>>(UiState.Loading, tick, version, reload) {
        value = UiState.Loading
        value =
            withContext(Dispatchers.IO) {
                healthDaysState(runCatching { HealthToday.read(repo, prefs, System.currentTimeMillis()) })
            }
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    var open by remember { mutableStateOf<HealthMetric?>(null) }
    var folder by rememberSaveable { mutableStateOf<HealthFolder?>(null) }
    val looks by app.healthDesk.finder.version.collectAsState()
    val news by produceState<FoundNews?>(null, looks, tick) { value = withContext(Dispatchers.IO) { runCatching { app.healthDesk.finder.news() }.getOrNull() } }
    val trialTick by app.healthDesk.trials.desk.version.collectAsState()
    val trials by produceState<TrialState?>(null, trialTick, tick) { value = withContext(Dispatchers.IO) { runCatching { app.healthDesk.trials.desk.state() }.getOrNull() } }
    val topbarSub = healthTopbarSub(days, zone)
    val scroll = rememberScrollState()
    var doctor by rememberSaveable { mutableStateOf(false) }
    var lab by rememberSaveable { mutableStateOf<String?>(null) }
    var found by rememberSaveable { mutableStateOf(false) }
    var trial by rememberSaveable { mutableStateOf(false) }
    var watch by rememberSaveable { mutableStateOf(false) }
    val trialAsked by app.healthDesk.trialOpen.collectAsState()
    LaunchedEffect(trialAsked) {
        if (trialAsked) {
            trial = true
            watch = false
            open = null
            doctor = false
            app.healthDesk.trialOpen.value = false
        }
    }
    val asked by app.healthDesk.metricOpen.collectAsState()
    LaunchedEffect(asked) {
        if (asked != null) {
            open = asked
            doctor = false
            found = false
            trial = false
            watch = false
            app.healthDesk.metricOpen.value = null
        }
    }
    if (doctor) {
        DoctorPage(app, zone) { doctor = false }
        return
    }
    open?.let { m ->
        MetricPage(app, m, zone, onBack = { open = null }, onLimits = onOpenSettings, onDoctor = { doctor = true })
        return
    }
    if (watch) {
        WatchPage(app, onAsk) { watch = false }
        return
    }
    if (trial) {
        TrialPage(app, onAsk) { trial = false }
        return
    }
    if (found) {
        FoundPage(app, onTrial = { trial = true }) { found = false }
        return
    }
    if (tab == FILES && lab != null) {
        LabRoute(app, lab.orEmpty(), zone, onDoctor = { doctor = true }) { lab = null }
        return
    }

    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(R.string.settings_health),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
            actions = {
                CpIconButton(
                    CpIcons.Refresh,
                    stringResource(R.string.health_refresh),
                    { reload++ },
                    tint = Cp.colors.accent,
                )
                CpIconButton(CpIcons.Sliders, stringResource(R.string.health_open_settings), onOpenSettings)
            },
            subtitle = topbarSub,
        )
        healthTabRow(tab) { tab = it }
        Column(
            Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = Space.page, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            when (tab) {
                0 -> {
                    Dangers(app, tick) { open = it }
                    WeekCard(app, tick) { open = HealthMetric.BLOOD_PRESSURE }
                    NextDoseCard(app, zone)
                    GoalCards(prefs)
                    TrialRow(trials) { trial = true }
                    news?.let { FoundRow(it) { found = true } }
                    todayContent(
                        days,
                        repo,
                        { m -> prefs.goal(m).takeIf { version >= 0 } },
                        { reload++ },
                    ) { open = it }
                    if (news == null) FoundRow(null) { found = true }
                }
                1 -> flowSection(days, app.healthBook, zone) { reload++ }
                FILES -> FilesTab(app, folder, zone, onLab = { lab = it }, onDoctor = { doctor = true }) { folder = it }
                else -> MindTab(app.healthBook, zone)
            }
            healthSettingsCard(onOpenSettings) { WatchRow(app) { watch = true } }
        }
        if (tab <= 1) HealthComposer(app, zone, onAsk)
    }
}

/** The fixed danger rule comes before everything else on the page and follows the clock (ADR-0113). */
@Composable
private fun Dangers(
    app: ClaventApp,
    tick: Long,
    onMeasured: (HealthMetric) -> Unit,
) {
    val version by app.healthDesk.danger.version.collectAsState()
    val now by produceState(emptyList<DangerNow>(), tick, version) {
        while (true) {
            val at = System.currentTimeMillis()
            value =
                withContext(Dispatchers.IO) {
                    // The newest one of the row itself: a later watch reading must not take its place.
                    val last =
                        DANGER_METRICS.associateWith { m ->
                            app.healthDesk.danger.run(m)?.let { run ->
                                runCatching { app.health.between(m, run.times.last(), run.times.last()).lastOrNull { it.judged } }.getOrNull()
                            }
                        }
                    dangersNow(app.healthDesk.danger, at, last::get)
                }
            delay(MINUTE_MS)
        }
    }
    now.forEach { d -> DangerCard(d) { onMeasured(d.last.metric) } }
}

private const val FILES = 2

private val DANGER_METRICS = listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.SPO2, HealthMetric.GLUCOSE)

/** Topbar second line (Stitch 15): the newest reading's source and time, or nothing before the first reading. */
@Composable
private fun healthTopbarSub(
    days: UiState<List<MetricDay>>,
    zone: ZoneId,
): String? {
    val latest =
        (days as? UiState.Content)?.value?.mapNotNull { it.latest }?.maxByOrNull { it.takenAt } ?: return null
    val day = Instant.ofEpochMilli(latest.takenAt).atZone(zone).toLocalDate()
    return lastReading(sourceLabel(latest.source, latest.metric), latest.takenAt, zone, today = day == LocalDate.now(zone))
}

/** Says what the time is: a bare "09.32" read like the time of the last sync, and an older day like this morning. */
@Composable
internal fun lastReading(
    source: String,
    takenAt: Long,
    zone: ZoneId,
    today: Boolean,
): String {
    if (today) return stringResource(R.string.health_topbar_sub, source, time(takenAt, zone))
    val locale = LocalContext.current.resources.configuration.locales[0]
    val day = DateTimeFormatter.ofPattern("d MMMM", locale).format(Instant.ofEpochMilli(takenAt).atZone(zone))
    return stringResource(R.string.health_topbar_sub_day, source, "$day ${time(takenAt, zone)}")
}

@Composable
private fun healthTabRow(
    tab: Int,
    onPick: (Int) -> Unit,
) {
    val labels =
        listOf(
            R.string.health_tab_today,
            R.string.health_tab_flow,
            R.string.health_tab_files,
            R.string.health_tab_mind,
        )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Space.page, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        labels.forEachIndexed { i, res -> CpFilterChip(tab == i, { onPick(i) }, stringResource(res)) }
    }
}

/** The Today tab's reading state; the dose and goal cards above it do not wait for the read. */
@Composable
private fun todayContent(
    state: UiState<List<MetricDay>>,
    repo: HealthRepo,
    goal: (HealthMetric) -> Double?,
    onRetry: () -> Unit,
    onOpen: (HealthMetric) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    when (val s = state) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> emptyState(stringResource(R.string.health_empty))
        is UiState.Error ->
            errorState(
                stringResource(R.string.health_load_failed),
                onRetry,
                stringResource(R.string.health_retry),
            )
        is UiState.Content -> TodayTab(s.value, repo, zone, goal, onOpen)
    }
}

/** The Timeline tab's reading state, then the timeline itself. */
@Composable
private fun flowSection(
    state: UiState<List<MetricDay>>,
    book: HealthBook,
    zone: ZoneId,
    onRetry: () -> Unit,
) {
    when (val s = state) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> FlowTab(emptyList(), book, zone)
        is UiState.Error ->
            errorState(
                stringResource(R.string.health_load_failed),
                onRetry,
                stringResource(R.string.health_retry),
            )
        is UiState.Content -> FlowTab(s.value, book, zone)
    }
}

/** The "choose what you measure" row that closes every Health tab. */
@Composable
private fun healthSettingsCard(
    onOpenSettings: () -> Unit,
    before: @Composable () -> Unit = {},
) {
    GroupCard(Modifier.padding(top = Space.md)) {
        before()
        SettingsRow(
            stringResource(R.string.health_open_settings),
            icon = CpIcons.Sliders,
            divider = false,
            onClick = onOpenSettings,
        )
    }
}

/** P0-12: a failed read is Error; no tracked metrics is Empty — never blended into one blank. */
internal fun healthDaysState(result: Result<List<MetricDay>>): UiState<List<MetricDay>> {
    return UiState.fromResult(result) { it.isEmpty() }
}

/** P0-12: the timeline follows the same rule as the Today read. */
internal fun flowState(result: Result<List<FlowItem>>): UiState<List<FlowItem>> {
    return UiState.fromResult(result) { it.isEmpty() }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")

internal fun time(
    t: Long,
    zone: ZoneId,
) = TIME.format(Instant.ofEpochMilli(t).atZone(zone))

@Composable
internal fun sourceLabel(
    source: String,
    metric: HealthMetric,
) = when {
    metric == HealthMetric.BLOOD_PRESSURE && Cuff.by(source) -> stringResource(R.string.health_source_cuff)
    source.equals(HealthToday.MANUAL, ignoreCase = true) -> stringResource(R.string.health_source_manual)
    source == WaterPlan.DAY_FILL -> stringResource(R.string.water_source_day_fill)
    else -> source
}

@Composable
internal fun unitLabel(m: HealthMetric) =
    when (m) {
        HealthMetric.SLEEP -> stringResource(R.string.health_unit_sleep)
        HealthMetric.STEPS -> stringResource(R.string.health_unit_steps)
        else -> m.unit
    }

internal val PRESSURE_SYS = Color(0xFFCF8A70)
internal val WATER = Color(0xFF8BACC7)

@Composable
private fun TodayTab(
    days: List<MetricDay>,
    repo: HealthRepo,
    zone: ZoneId,
    goal: (HealthMetric) -> Double?,
    onOpen: (HealthMetric) -> Unit,
) {
    val now = remember(days) { System.currentTimeMillis() }
    val pressure by produceState(emptyList<Usual>(), now) {
        val tracked = days.any { it.metric == HealthMetric.BLOOD_PRESSURE }
        // Without a band the chart is still right, so a failed read only leaves it out.
        value =
            withContext(Dispatchers.IO) {
                runCatching { if (tracked) usualPressure(repo, now, zone) else emptyList() }.getOrDefault(emptyList())
            }
    }
    val normals by produceState(emptyMap<HealthMetric, Normal>(), now) {
        val tracked = days.map { it.metric }.filter { it in Normal.METRICS }
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    tracked.mapNotNull { m -> normalOf(m, normalRows(repo, m, now), now, zone)?.let { m to it } }.toMap()
                }.getOrDefault(emptyMap())
            }
    }
    todaySections(days, repo, HealthNow(zone, now, pressure, normals), goal, onOpen, weekOpen = false)
}

/**
 *2.0 Today (Stitch 15): BUGÜN hero tiles, the wide blood-sugar card, the 7-day chart, sleep, then the
 *remaining tiles (weight, height, water) exactly as before. Pure presentation over [days] so screenshots
 *and tests render it with fake readings; every tile still opens the metric dialog.
 */
@Composable
internal fun todaySections(
    days: List<MetricDay>,
    repo: HealthRepo,
    at: HealthNow,
    goal: (HealthMetric) -> Double?,
    onOpen: (HealthMetric) -> Unit,
    weekOpen: Boolean = true,
) {
    val by = days.associateBy { it.metric }
    val zone = at.zone
    OwnNormal(at.normals)
    TitledSection(stringResource(R.string.health_yours)) { heroGrid(by, goal, at, onOpen) }
    by[HealthMetric.WATER]?.let { WaterTile(it, repo, at, goal(HealthMetric.WATER)) }
    glucoseCard(by[HealthMetric.GLUCOSE], zone, onOpen)
    sleepCard(by[HealthMetric.SLEEP], at.normals[HealthMetric.SLEEP], zone, onOpen)
    restTiles(by, zone, goal, onOpen)
    if (days.any { it.week.isNotEmpty() }) {
        Fold(stringResource(R.string.health_fold_week), start = weekOpen) {
            weekChartSection(days, at, onOpen)
            healthNoteCard(days)
        }
    }
    Text(
        stringResource(R.string.health_footer_private),
        Modifier.fillMaxWidth().padding(top = Space.lg),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelTertiary,
    )
}

@Composable
internal fun Card(
    modifier: Modifier = Modifier,
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.clip(Radius.xl).panelFill().hairline(Radius.xl, Cp.colors.border)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .heightIn(min = Space.touch).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) { content() }
}

/** A wide [Card] with its own heading above it. */
@Composable
internal fun TitledCard(
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) = TitledSection(label) { Card(Modifier.fillMaxWidth(), label, onClick, content) }
