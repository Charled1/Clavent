package dev.clavent.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.health.Cuff
import dev.clavent.health.DoseState
import dev.clavent.health.DoseStatus
import dev.clavent.health.EntryType
import dev.clavent.health.FlowItem
import dev.clavent.health.HealthBook
import dev.clavent.health.FoundNews
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.HealthToday
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.health.TrialState
import dev.clavent.health.judged
import dev.clavent.signal.Usual
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The Health area (ADR-0045, mockup round 2 approved 2026-12-05). Slice 1: Today (values first, a tile opens the last
 * seven days and a manual entry, plus the next dose), Timeline, File (labs, medicines, reports, complaints, doctor notes,
 * the doctor summary) and Mind (stress, breathing).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
                healthDaysState(runCatching { HealthToday.read(repo, prefs, System.currentTimeMillis(), zone) })
            }
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    var open by remember { mutableStateOf<HealthMetric?>(null) }
    var folder by rememberSaveable { mutableStateOf<HealthFolder?>(null) }
    val looks by app.healthFinder.version.collectAsState()
    val news by produceState<FoundNews?>(null, looks, tick) { value = withContext(Dispatchers.IO) { runCatching { app.healthFinder.news() }.getOrNull() } }
    val trialTick by app.trialNotifier.desk.version.collectAsState()
    val trials by produceState<TrialState?>(null, trialTick, tick) { value = withContext(Dispatchers.IO) { runCatching { app.trialNotifier.desk.state() }.getOrNull() } }
    val topbarSub = healthTopbarSub(days, zone)
    val scroll = rememberScrollState()
    var doctor by rememberSaveable { mutableStateOf(false) }
    var lab by rememberSaveable { mutableStateOf<String?>(null) }
    var found by rememberSaveable { mutableStateOf(false) }
    var trial by rememberSaveable { mutableStateOf(false) }
    var watch by rememberSaveable { mutableStateOf(false) }
    val trialAsked by app.healthTrialOpen.collectAsState()
    LaunchedEffect(trialAsked) {
        if (trialAsked) {
            trial = true
            watch = false
            open = null
            doctor = false
            app.healthTrialOpen.value = false
        }
    }
    val asked by app.healthOpen.collectAsState()
    LaunchedEffect(asked) {
        if (asked != null) {
            open = asked
            doctor = false
            found = false
            trial = false
            watch = false
            app.healthOpen.value = null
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
    val version by app.healthDanger.version.collectAsState()
    val now by produceState(emptyList<DangerNow>(), tick, version) {
        while (true) {
            val at = System.currentTimeMillis()
            value =
                withContext(Dispatchers.IO) {
                    // The newest one of the row itself: a later watch reading must not take its place.
                    val last =
                        DANGER_METRICS.associateWith { m ->
                            app.healthDanger.run(m)?.let { run ->
                                runCatching { app.health.between(m, run.times.last(), run.times.last()).lastOrNull { it.judged } }.getOrNull()
                            }
                        }
                    dangersNow(app.healthDanger, at, last::get)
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
    return lastReading(sourceLabel(latest.source, latest.metric), latest.takenAt, zone, today = day == java.time.LocalDate.now(zone))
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
    val locale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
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

private fun time(
    t: Long,
    zone: ZoneId,
) = TIME.format(Instant.ofEpochMilli(t).atZone(zone))

@Composable
internal fun sourceLabel(
    source: String,
    metric: HealthMetric,
) =
    when {
        metric == HealthMetric.BLOOD_PRESSURE && Cuff.by(source) -> stringResource(R.string.health_source_cuff)
        source.equals(HealthToday.MANUAL, ignoreCase = true) -> stringResource(R.string.health_source_manual)
        source == dev.clavent.health.WaterPlan.DAY_FILL -> stringResource(R.string.water_source_day_fill)
        else -> source
    }

@Composable
internal fun unitLabel(m: HealthMetric) =
    when (m) {
        HealthMetric.SLEEP -> stringResource(R.string.health_unit_sleep)
        HealthMetric.STEPS -> stringResource(R.string.health_unit_steps)
        else -> m.unit
    }

private val PRESSURE_SYS = Color(0xFFFF7A90)
private val WATER = Color(0xFF5FB7FF)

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
    todaySections(days, repo, HealthNow(zone, now, pressure, normals), goal, onOpen)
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
) {
    val by = days.associateBy { it.metric }
    val zone = at.zone
    OwnNormal(at.normals)
    TitledSection(stringResource(R.string.health_yours)) { heroGrid(by, goal, at, onOpen) }
    glucoseCard(by[HealthMetric.GLUCOSE], zone, onOpen)
    weekChartSection(days, at, onOpen)
    sleepCard(by[HealthMetric.SLEEP], at.normals[HealthMetric.SLEEP], zone, onOpen)
    restTiles(by, zone, goal, onOpen)
    by[HealthMetric.WATER]?.let { WaterTile(it, repo, at, goal(HealthMetric.WATER)) }
    healthNoteCard(days)
    Text(
        stringResource(R.string.health_footer_private),
        Modifier.fillMaxWidth().padding(top = Space.lg),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelTertiary,
    )
}

private val HERO_METRICS =
    listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE, HealthMetric.SPO2, HealthMetric.STEPS)

private val WEEK_CHART_METRICS =
    listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE, HealthMetric.SLEEP, HealthMetric.STEPS)

/** The last seven days as short weekday labels, oldest first (Stitch 15 chart axis). */
internal fun weekDayLabels(
    today: LocalDate,
    locale: Locale,
): List<String> =
    (WEEK_DAYS - 1 downTo 0).map {
        today.minusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
    }

private const val WEEK_DAYS = 7
private const val PERCENT = 100

/** Goal progress as a fraction in 0..1 (the steps ring). */
internal fun goalFraction(
    value: Double,
    goal: Double,
): Float = (value / goal).toFloat().coerceIn(0f, 1f)

/** Sleep quality 0-100 as a fraction in 0..1 (the sleep bar). */
internal fun qualityFraction(quality: Int): Float = quality.coerceIn(0, PERCENT).toFloat() / PERCENT

/** Grouped integer for the steps tile ("6.240" in tr, "6,240" in en). */
internal fun groupedNumber(
    value: Double,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).format(value.toLong())

/** This week's average of [metric]'s first value; null with fewer than two readings (no claim on thin data). */
internal fun weekAverage(
    days: List<MetricDay>,
    metric: HealthMetric,
): Double? {
    val week = days.firstOrNull { it.metric == metric }?.week.orEmpty()
    return if (week.size < 2) null else week.map { it.reading.v1 }.average()
}

@Composable
private fun Card(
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
private fun TitledCard(
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) = TitledSection(label) { Card(Modifier.fillMaxWidth(), label, onClick, content) }

@Composable
private fun heroGrid(
    by: Map<HealthMetric, MetricDay>,
    goal: (HealthMetric) -> Double?,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    HERO_METRICS.mapNotNull { by[it] }.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            row.forEach { d ->
                val stepGoal = if (d.metric == HealthMetric.STEPS) goal(d.metric) else null
                heroTile(d, stepGoal, at, Modifier.weight(1f)) { onOpen(d.metric) }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun heroTile(
    d: MetricDay,
    stepGoal: Double?,
    at: HealthNow,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(d.metric))
    val locale = LocalConfiguration.current.locales[0]
    Card(modifier, label, onClick) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                label,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelTertiary,
            )
            val last = d.latest
            if (d.metric == HealthMetric.STEPS && stepGoal != null && last != null) {
                goalRing(goalFraction(last.reading.v1, stepGoal))
            } else {
                StateDot(metricDotColor(d.metric), size = Space.sm)
            }
        }
        val last = d.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
            return@Card
        }
        heroValueRow(d, last, locale)
        RangeStrip(at.normals[d.metric])
        val subline =
            if (d.metric == HealthMetric.STEPS && stepGoal != null) {
                stringResource(
                    R.string.health_steps_of,
                    groupedNumber(last.reading.v1, locale),
                    groupedNumber(stepGoal, locale),
                )
            } else {
                time(last.takenAt, at.zone) + " · " + sourceLabel(last.source, last.metric)
            }
        Text(subline, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
    }
}

@Composable
private fun heroValueRow(
    d: MetricDay,
    last: Measurement,
    locale: Locale,
) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        val value =
            if (d.metric == HealthMetric.STEPS) {
                groupedNumber(last.reading.v1, locale)
            } else {
                HealthFormat.value(d.metric, last.reading)
            }
        Text(
            value,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Cp.colors.labelPrimary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            unitLabel(d.metric),
            Modifier.padding(bottom = Space.xxs),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private const val FULL_TURN = 360f
private const val QUARTER_TURN = 90f

@Composable
private fun goalRing(fraction: Float) {
    val c = Cp.colors
    Canvas(Modifier.size(Space.xxl)) {
        drawArc(c.bgModule, -QUARTER_TURN, FULL_TURN, useCenter = false, style = Stroke(width = Space.xs.toPx()))
        drawArc(
            c.accent,
            -QUARTER_TURN,
            FULL_TURN * fraction,
            useCenter = false,
            style = Stroke(width = Space.xs.toPx()),
        )
    }
}

@Composable
private fun metricDotColor(m: HealthMetric): Color =
    when (m) {
        HealthMetric.BLOOD_PRESSURE -> Cp.colors.accent
        HealthMetric.PULSE -> Cp.colors.error
        HealthMetric.SPO2 -> Cp.colors.success
        HealthMetric.GLUCOSE -> Cp.colors.warn
        HealthMetric.WATER -> Cp.colors.info
        else -> Cp.colors.labelTertiary
    }

@Composable
private fun glucoseCard(
    d: MetricDay?,
    zone: ZoneId,
    onOpen: (HealthMetric) -> Unit,
) {
    val day = d ?: return
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.GLUCOSE))
    TitledCard(label, { onOpen(HealthMetric.GLUCOSE) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val last = day.latest
                if (last == null) {
                    Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
                    Text(
                        stringResource(R.string.health_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelTertiary,
                    )
                } else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(
                            HealthFormat.value(HealthMetric.GLUCOSE, last.reading),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Cp.colors.labelPrimary,
                        )
                        Text(
                            unitLabel(HealthMetric.GLUCOSE),
                            Modifier.padding(bottom = Space.xxs),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelTertiary,
                        )
                    }
                    Text(
                        time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelTertiary,
                    )
                }
            }
            addPill { onOpen(HealthMetric.GLUCOSE) }
        }
    }
}

@Composable
private fun addPill(onClick: () -> Unit) {
    val label = stringResource(R.string.health_glucose_add)
    Row(
        Modifier.heightIn(min = Space.touch).clip(CircleShape).background(Cp.colors.accentSoft)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText, maxLines = 1)
    }
}

@Composable
private fun weekChartSection(
    days: List<MetricDay>,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    val options = WEEK_CHART_METRICS.filter { m -> days.any { it.metric == m } }
    if (options.isEmpty()) return
    var picked by remember { mutableStateOf(options.first().key) }
    val metric = options.firstOrNull { it.key == picked } ?: options.first()
    val day = days.first { it.metric == metric }
    TitledSection(stringResource(R.string.health_week)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            options.forEach { m ->
                CpFilterChip(m == metric, { picked = m.key }, stringResource(HEALTH_METRIC_LABELS.getValue(m)))
            }
        }
        weekChartCard(day, at, onOpen)
    }
}

@Composable
private fun weekChartCard(
    day: MetricDay,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(day.metric))
    Card(Modifier.fillMaxWidth(), label, { onOpen(day.metric) }) {
        val points = { value: (Reading) -> Double? -> weekPoints(day.week, at.today, at.zone, value) }
        val lines =
            if (day.metric == HealthMetric.BLOOD_PRESSURE) {
                listOf(
                    WeekLine(points { it.v1 }, PRESSURE_SYS, at.pressure.getOrNull(0)),
                    WeekLine(points { it.v2 }, Cp.colors.accent, at.pressure.getOrNull(1)),
                )
            } else {
                listOf(WeekLine(points { it.v1 }, Cp.colors.accent))
            }
        val drawn = day.week.size >= 2 && lines.any { it.points.isNotEmpty() }
        chartLegend(day.metric, banded = drawn && lines.any { it.usual != null })
        if (drawn) {
            val desc = stringResource(R.string.health_week_chart_desc, label)
            WeekLines(lines, Modifier.fillMaxWidth().height(88.dp).semantics { contentDescription = desc })
            chartDayLabels(at)
        } else {
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun chartLegend(
    metric: HealthMetric,
    banded: Boolean,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (metric == HealthMetric.BLOOD_PRESSURE) {
            legendDot(PRESSURE_SYS, stringResource(R.string.health_sys))
            Spacer(Modifier.width(Space.sm))
            legendDot(Cp.colors.accent, stringResource(R.string.health_dia))
        } else {
            legendDot(Cp.colors.accent, stringResource(HEALTH_METRIC_LABELS.getValue(metric)))
        }
        Spacer(Modifier.weight(1f))
        if (banded) {
            Text(
                stringResource(R.string.health_usual_range),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun legendDot(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        StateDot(color, size = Space.sm)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun chartDayLabels(at: HealthNow) {
    val locale = LocalConfiguration.current.locales[0]
    val labels = weekDayLabels(at.today, locale)
    Row(Modifier.fillMaxWidth().padding(top = Space.sm)) {
        labels.forEachIndexed { i, text ->
            val lastDay = i == labels.lastIndex
            Text(
                text,
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = if (lastDay) Cp.colors.labelPrimary else Cp.colors.labelTertiary,
                fontWeight = if (lastDay) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun sleepCard(
    d: MetricDay?,
    normal: Normal?,
    zone: ZoneId,
    onOpen: (HealthMetric) -> Unit,
) {
    val day = d ?: return
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.SLEEP))
    TitledCard(label, { onOpen(HealthMetric.SLEEP) }) {
        val last = day.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
            return@TitledCard
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                HealthFormat.value(HealthMetric.SLEEP, last.reading),
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Cp.colors.labelPrimary,
            )
            Text(
                unitLabel(HealthMetric.SLEEP),
                Modifier.padding(bottom = Space.xxs),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        RangeStrip(normal)
        last.reading.quality?.let { q ->
            Box(
                Modifier.fillMaxWidth().height(Space.md).clip(CircleShape).background(Cp.colors.bgModule),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(qualityFraction(q))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Cp.colors.accent),
                )
            }
            legendDot(Cp.colors.accent, stringResource(R.string.health_sleep_quality, q))
        }
        Text(
            time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
    }
}

@Composable
private fun restTiles(
    by: Map<HealthMetric, MetricDay>,
    zone: ZoneId,
    goal: (HealthMetric) -> Double?,
    onOpen: (HealthMetric) -> Unit,
) {
    val tiles = listOfNotNull(by[HealthMetric.WEIGHT], by[HealthMetric.HEIGHT])
    if (tiles.isEmpty()) return
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        tiles.forEach { d ->
            val extra =
                if (d.metric == HealthMetric.WEIGHT) {
                    HealthToday.bmi(d.latest?.reading?.v1, by[HealthMetric.HEIGHT]?.latest?.reading?.v1)
                        ?.let { stringResource(R.string.health_bmi, String.format(Locale.ROOT, "%.1f", it)) }
                        ?: goal(d.metric)?.let { stringResource(R.string.health_goal_on_tile, goalText(d.metric, it)) }
                } else {
                    null
                }
            Tile(d, extra, zone, Modifier.weight(1f).fillMaxHeight()) { onOpen(d.metric) }
        }
    }
}

@Composable
private fun healthNoteCard(days: List<MetricDay>) {
    val pulseAvg = weekAverage(days, HealthMetric.PULSE)
    val sleepAvg = if (pulseAvg == null) weekAverage(days, HealthMetric.SLEEP) else null
    val locale = LocalConfiguration.current.locales[0]
    val note =
        when {
            pulseAvg != null ->
                stringResource(R.string.health_note_pulse, groupedNumber(pulseAvg, locale))
            sleepAvg != null ->
                stringResource(
                    R.string.health_note_sleep,
                    HealthFormat.value(HealthMetric.SLEEP, Reading(sleepAvg)),
                )
            else -> return
        }
    Group(stringResource(R.string.health_note_section)) {
        Row(Modifier.padding(Space.lg), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Box(
                Modifier.size(Space.xxl).clip(CircleShape).background(Cp.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("✦", color = Cp.colors.accentText, style = MaterialTheme.typography.titleMedium)
            }
            Text(note, Modifier.weight(1f), color = Cp.colors.labelPrimary)
        }
    }
}

@Composable
private fun Tile(
    d: MetricDay,
    extra: String?,
    zone: ZoneId,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(d.metric))
    Card(modifier, label, onClick) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            extra?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary) }
        }
        val last = d.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(stringResource(R.string.health_empty), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            return@Card
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                HealthFormat.value(d.metric, last.reading),
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Cp.colors.labelPrimary,
            )
            Text(
                unitLabel(d.metric),
                Modifier.padding(bottom = 3.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        Text(
            time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
    }
}

@Composable
private fun WaterTile(
    d: MetricDay,
    repo: HealthRepo,
    at: HealthNow,
    goal: Double?,
) {
    val scope = rememberCoroutineScope()
    val total = HealthToday.todayTotal(d.week, at.now, at.zone)
    val glasses = (total / HealthToday.GLASS_ML).toInt()
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.WATER))
    Card(Modifier.fillMaxWidth(), label, onClick = {
        scope.launch(Dispatchers.IO) { runCatching { HealthToday.addWater(repo, System.currentTimeMillis(), at.zone) } }
    }) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            Text(
                pluralStringResource(
                    R.plurals.health_glasses,
                    glasses,
                    String.format(Locale.ROOT, "%.2f", total / 1000).trimEnd('0').trimEnd('.'),
                    glasses,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelSecondary,
            )
        }
        Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            repeat(maxOf(goal?.let { (it / HealthToday.GLASS_ML).toInt() } ?: 8, glasses)) { i ->
                Box(Modifier.weight(1f).height(16.dp).clip(Radius.sm).background(if (i < glasses) WATER else Cp.colors.bgModule))
            }
        }
        Text(stringResource(R.string.health_water_tap), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
    }
}

@Composable
private fun FlowTab(
    days: List<MetricDay>,
    book: HealthBook,
    zone: ZoneId,
) {
    var tick by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf<UiState<List<FlowItem>>>(UiState.Loading) }
    LaunchedEffect(days, tick) {
        items = UiState.Loading
        val to = System.currentTimeMillis()
        val from = to - 7 * 86_400_000L
        items =
            withContext(Dispatchers.IO) {
                flowState(
                    runCatching {
                        FlowItem.merge(days.flatMap { it.week }, book.doses(from, to), book.meds(), book.entries(null, from, to))
                    },
                )
            }
    }
    when (val s = items) {
        UiState.Loading -> loadingBlock()
        UiState.Empty -> emptyState(stringResource(R.string.health_flow_empty))
        is UiState.Error ->
            errorState(
                stringResource(R.string.health_load_failed),
                { tick++ },
                stringResource(R.string.health_retry),
            )
        is UiState.Content -> flowContent(s.value, zone)
    }
}

/** The merged timeline itself; [FlowTab] owns its Loading/Empty/Error states. */
@Composable
private fun flowContent(
    all: List<FlowItem>,
    zone: ZoneId,
) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val dayFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMMM EEEE", locale) }
    all.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }.forEach { (date, rows) ->
        Group(dayFmt.format(date)) {
            rows.forEach {
                when (it) {
                    is FlowItem.Reading -> FlowRow(it.m, zone)
                    is FlowItem.Dose ->
                        FlowLine(
                            it.med.name + " · " + it.med.dose,
                            doseLabel(if (it.log.status == DoseStatus.TAKEN) DoseState.TAKEN else DoseState.SKIPPED),
                            it.at,
                            zone,
                        )
                    is FlowItem.Entry ->
                        if (it.e.type == EntryType.STRESS) {
                            FlowLine(
                                stringResource(R.string.health_stress_score, it.e.score ?: 0),
                                (it.e.tags + it.e.title).filter(
                                    String::isNotBlank,
                                ).joinToString(", ").ifEmpty { stringResource(entryKindRes(it.e.type)) },
                                it.at,
                                zone,
                            )
                        } else {
                            FlowLine(it.e.title, stringResource(entryKindRes(it.e.type)), it.at, zone)
                        }
                }
            }
        }
    }
}

/** The kind an Akış row names under its title (every type its own; no fallback that mislabels a new one). */
internal fun entryKindRes(t: EntryType) =
    when (t) {
        EntryType.COMPLAINT -> R.string.health_folder_complaints
        EntryType.REPORT -> R.string.health_folder_reports
        EntryType.DOCTOR_NOTE -> R.string.health_folder_notes
        EntryType.QUESTION -> R.string.health_folder_questions
        EntryType.STRESS -> R.string.health_stress_title
    }

@Composable
private fun FlowLine(
    title: String,
    detail: String,
    at: Long,
    zone: ZoneId,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Cp.colors.labelPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
        Text(time(at, zone), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun FlowRow(
    m: Measurement,
    zone: ZoneId,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(HEALTH_METRIC_LABELS.getValue(m.metric)) + " · " +
                    HealthFormat.value(m.metric, m.reading) + " " + unitLabel(m.metric),
                color = Cp.colors.labelPrimary,
            )
            Text(
                sourceLabel(m.source, m.metric) + (m.note?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        Text(time(m.takenAt, zone), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}
