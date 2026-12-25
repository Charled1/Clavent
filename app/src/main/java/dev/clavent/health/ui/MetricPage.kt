package dev.clavent.health.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.CuffWeek
import dev.clavent.health.HealthDay
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthParse
import dev.clavent.health.HealthToday
import dev.clavent.health.Limits
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.health.WeekState
import dev.clavent.health.judged
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private const val LAST_ROWS = 7

/** One metric's last eight weeks. */
internal data class MetricStory(
    val metric: HealthMetric,
    val rows: List<Measurement>,
    val now: Long,
    val zone: ZoneId,
    val limits: Limits = Limits(null, null),
) {
    val normal: Normal? = normalOf(metric, rows, now, zone)
    val watch: List<Measurement> = rows.filterNot { it.judged }
}

/** One measurement: today inside the own range, a new number, and the last ones (ADR-0113). */
@Composable
internal fun MetricPage(
    app: ClaventApp,
    metric: HealthMetric,
    zone: ZoneId,
    onBack: () -> Unit,
    onLimits: () -> Unit,
    onDoctor: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val repo = app.health
    val prefs = app.healthPrefs
    val desk = app.healthDesk.week.desk
    val scope = rememberCoroutineScope()
    val tick by repo.changes().collectAsState(0L)
    val version by prefs.version.collectAsState()
    var again by remember { mutableStateOf(0) }
    val plan by desk.version.collectAsState()
    val week by produceState<WeekState?>(null, tick, plan) {
        if (metric == HealthMetric.BLOOD_PRESSURE) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                        desk.seen()
                        desk.state()
                    }.getOrNull()
                }
        }
    }
    val change = { what: () -> Unit ->
        scope.launch(Dispatchers.IO) {
            what()
            app.healthDesk.week.refresh()
        }
        Unit
    }
    val act = WeekActions({ change { desk.start() } }, { change(desk::stop) }, { change { desk.undo() } }, { change(desk::keep) }, onDoctor)
    val story by produceState<UiState<MetricStory>>(UiState.Loading, metric, tick, version, again) {
        val now = System.currentTimeMillis()
        value =
            withContext(Dispatchers.IO) {
                UiState.fromResult(runCatching { MetricStory(metric, normalRows(repo, metric, now), now, zone, prefs.limits(metric)) }) { false }
            }
    }
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(HEALTH_METRIC_LABELS.getValue(metric)),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
        )
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            when (val s = story) {
                is UiState.Content ->
                    MetricBody(s.value, onLimits, week, act) { reading ->
                        val m = Measurement(metric = metric, takenAt = System.currentTimeMillis(), reading = reading, source = HealthToday.MANUAL)
                        scope.launch(Dispatchers.IO) { runCatching { repo.upsert(m) } }
                    }
                is UiState.Error -> errorState(stringResource(R.string.health_load_failed), { again++ }, stringResource(R.string.health_retry))
                else -> loadingBlock()
            }
        }
    }
}

@Composable
internal fun MetricBody(
    s: MetricStory,
    onLimits: () -> Unit,
    week: WeekState? = null,
    act: WeekActions = WeekActions(),
    onSave: (Reading) -> Unit,
) {
    val n = s.normal
    when {
        n?.usual != null -> InOwnRange(n, s)
        n != null -> {
            MoneyHeadline(fewSentence(n))
            FewDays(n)
        }
        else -> MoneyHeadline(headOf(s))
    }
    NewReading(s.metric, onSave)
    if (week != null) WeekSection(week, CuffWeek.place(s.now, s.zone).second, act)
    if (n != null) Lower(n)
    if (s.metric == HealthMetric.BLOOD_PRESSURE) {
        FromWatch(s)
        if (n?.usual == null || week?.running == true) HowToMeasure()
    }
    LastOnes(s)
    if (s.metric in LIMIT_METRICS) {
        val set = limitsText(s.limits)
        MoneySection(stringResource(R.string.settings_health_limits_title)) {
            MoneyLine(
                set ?: stringResource(R.string.health_limit_none),
                stringResource(R.string.health_limit_note),
                action = stringResource(if (set == null) R.string.health_limit_write else R.string.model_services_change),
                onAction = onLimits,
                last = true,
            )
        }
    }
}

/** A metric that has no range of its own, or no judged record yet. */
@Composable
private fun headOf(s: MetricStory): String {
    val last = s.rows.lastOrNull { it.judged } ?: return stringResource(R.string.health_empty)
    val total = s.metric == HealthMetric.WATER && HealthDay.of(last.takenAt, s.zone) == HealthDay.of(s.now, s.zone)
    val shown = if (total) Reading(HealthToday.todayTotal(s.rows, s.now, s.zone)) else last.reading
    return stringResource(R.string.health_last_value, withUnit(s.metric, HealthFormat.value(s.metric, shown)))
}

@Composable
private fun withUnit(
    m: HealthMetric,
    value: String,
) = (value + " " + unitLabel(m)).trim()

@Composable
private fun InOwnRange(
    n: Normal,
    s: MetricStory,
) {
    val usual = n.usual ?: return
    val spot = n.spot
    val head =
        when (spot) {
            null -> R.string.health_nothing_today
            Spot.HIGH -> R.string.health_page_high
            Spot.HIGH_END -> R.string.health_page_high_end
            Spot.INSIDE -> R.string.health_page_inside
            Spot.LOW_END -> R.string.health_page_low_end
            Spot.LOW -> R.string.health_page_low
        }
    val value = n.today?.let { normalText(n.metric, it, exact = true) }.orEmpty()
    MoneyHeadline(stringResource(head, todayWord(n.time), value))
    val range =
        when (n.time) {
            DayTime.DAY -> R.string.health_range_days
            DayTime.MORNING -> R.string.health_range_mornings
            DayTime.EVENING -> R.string.health_range_evenings
        }
    MoneyText(stringResource(range, normalText(n.metric, usual.low), normalText(n.metric, usual.high)))
    WeeksView(n, HealthDay.of(s.now, s.zone))
    MoneyNote(moundNote(n) + if (n.outside) " " + stringResource(R.string.health_outside_note) else "")
}

/** The number typed in by hand: one field, or two for a blood pressure. */
@Composable
private fun NewReading(
    metric: HealthMetric,
    onSave: (Reading) -> Unit,
) {
    var first by rememberSaveable(metric) { mutableStateOf("") }
    var second by rememberSaveable(metric) { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    val pressure = metric == HealthMetric.BLOOD_PRESSURE

    fun save() {
        val reading = HealthParse.reading(metric, if (pressure) "$first/$second" else first).getOrNull()
        failed = reading == null
        if (reading == null) return
        onSave(reading)
        saved = HealthFormat.value(metric, reading)
        first = ""
        second = ""
    }
    MoneySection(stringResource(R.string.health_new_reading)) {
        Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            val change = { set: (String) -> Unit ->
                { t: String ->
                    set(t)
                    failed = false
                    saved = null
                }
            }
            val label = if (pressure) stringResource(R.string.health_sys) else stringResource(R.string.health_add_hint, example(metric))
            Field(first, label, metric, last = !pressure, failed, Modifier.weight(1f), ::save, change { first = it })
            if (pressure) Field(second, stringResource(R.string.health_dia), metric, last = true, failed, Modifier.weight(1f), ::save, change { second = it })
        }
        saved?.let { MoneyNote(stringResource(R.string.health_quick_saved, withUnit(metric, it))) }
        if (failed) Text(stringResource(R.string.health_add_failed), Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodySmall, color = Cp.colors.error)
        val ready = first.isNotBlank() && (!pressure || second.isNotBlank())
        CpButton(stringResource(R.string.health_save), ::save, Modifier.padding(top = Space.md), enabled = ready)
    }
}

@Composable
private fun Field(
    value: String,
    label: String,
    metric: HealthMetric,
    last: Boolean,
    failed: Boolean,
    modifier: Modifier,
    onDone: () -> Unit,
    onChange: (String) -> Unit,
) = OutlinedTextField(
    value,
    onChange,
    modifier,
    singleLine = true,
    label = { Text(label) },
    isError = failed,
    keyboardOptions =
        KeyboardOptions(
            // A night is typed as 7:15, and number keys have no colon.
            keyboardType = if (metric == HealthMetric.SLEEP) KeyboardType.Text else KeyboardType.Decimal,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
        ),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
)

private fun example(metric: HealthMetric) =
    when (metric) {
        HealthMetric.BLOOD_PRESSURE -> "128/82"
        HealthMetric.SLEEP -> "7:15"
        HealthMetric.WEIGHT -> "81.4"
        HealthMetric.GLUCOSE -> "95"
        HealthMetric.SPO2 -> "97"
        HealthMetric.PULSE -> "66"
        HealthMetric.HEIGHT -> "180"
        HealthMetric.WATER -> "250"
        HealthMetric.STEPS -> "5200"
    }

@Composable
private fun Lower(n: Normal) {
    val range = n.lower ?: return
    val now = n.lowerToday?.let { " " + it.roundToInt() }.orEmpty()
    MoneySection(stringResource(R.string.health_dia) + now) {
        MoneyText(stringResource(R.string.health_usually, normalText(n.metric, range.low), normalText(n.metric, range.high)))
    }
}

/** What the watch said next to the cuff, and that it is kept apart. */
@Composable
private fun FromWatch(s: MetricStory) {
    val last = s.watch.lastOrNull() ?: return
    val day = HealthDay.of(last.takenAt, s.zone)
    val cuff = s.rows.filter { it.judged && HealthDay.of(it.takenAt, s.zone) == day }.minByOrNull { abs(it.takenAt - last.takenAt) }
    val gap = cuff?.let { abs(it.reading.v1 - last.reading.v1).roundToInt() } ?: 0
    val kept = stringResource(R.string.health_watch_kept)
    MoneySection(stringResource(if (gap > 0) R.string.health_watch_differs else R.string.health_watch_title)) {
        val said =
            if (cuff != null && gap > 0) {
                stringResource(R.string.health_watch_gap, HealthFormat.value(s.metric, last.reading), HealthFormat.value(s.metric, cuff.reading), gap)
            } else {
                stringResource(R.string.health_watch_last, HealthFormat.value(s.metric, last.reading))
            }
        MoneyText("$said $kept")
    }
}

@Composable
private fun HowToMeasure() {
    MoneySection(stringResource(R.string.health_how_title)) { MoneyText(stringResource(R.string.health_how)) }
}

@Composable
private fun LastOnes(s: MetricStory) {
    if (s.rows.isEmpty()) return
    val locale = LocalConfiguration.current.locales[0]
    val at = remember(locale) { DateTimeFormatter.ofPattern("d MMMM HH:mm", locale) }
    val shown = s.rows.takeLast(LAST_ROWS).reversed()
    MoneySection(pluralStringResource(R.plurals.health_last_rows, shown.size, shown.size)) {
        shown.forEachIndexed { i, m ->
            val from = sourceLabel(m.source, m.metric) + (m.note?.let { ", $it" } ?: "")
            MoneyLine(
                withUnit(m.metric, HealthFormat.value(m.metric, m.reading)),
                at.format(Instant.ofEpochMilli(m.takenAt).atZone(s.zone)) + ", " + from,
                last = i == shown.lastIndex,
            )
        }
    }
}
