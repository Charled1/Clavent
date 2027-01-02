package dev.clavent.health.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.Trial
import dev.clavent.health.TrialDesk
import dev.clavent.health.TrialEnd
import dev.clavent.health.TrialGap
import dev.clavent.health.TrialMath
import dev.clavent.health.TrialOutcome
import dev.clavent.health.TrialResult
import dev.clavent.health.TrialSetup
import dev.clavent.health.TrialState
import dev.clavent.health.TrialTopic
import dev.clavent.health.TrialVerdict
import dev.clavent.health.TrialView
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.math.max

/** What the page can do; every one of them is the user's own tap. */
internal class TrialActions(
    val draft: (TrialSetup) -> Unit = {},
    val drop: () -> Unit = {},
    val start: () -> Unit = {},
    val answer: (LocalDate, Boolean) -> Unit = { _, _ -> },
    val rest: () -> Unit = {},
    val stop: () -> Unit = {},
    val extend: () -> Unit = {},
    val habit: (TrialSetup) -> Unit = {},
)

/** The small trials (ADR-0113): one sentence to set one up, the days while it runs, and what came out. */
@Composable
internal fun TrialPage(
    app: ClaventApp,
    onAsk: (String) -> Unit,
    onBack: () -> Unit,
) {
    val desk = app.healthDesk.trials.desk
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val rows by app.health.changes().collectAsState(0L)
    val version by desk.version.collectAsState()
    val state by produceState<TrialState?>(null, version, rows) { value = withContext(Dispatchers.IO) { runCatching { desk.state() }.getOrNull() } }
    val spread by produceState<Double?>(null, state?.memory?.draft, rows) {
        value = state?.memory?.draft?.let { d -> withContext(Dispatchers.IO) { runCatching { desk.spread(d) }.getOrNull() } }
    }
    LaunchedEffect(state) {
        // What is on the screen now has been seen; the reminder goes with it.
        if (state == null) return@LaunchedEffect
        desk.opened()
        desk.seen()
        app.healthDesk.trials.refresh()
    }

    fun act(what: TrialDesk.() -> Unit): () -> Unit =
        {
            scope.launch(Dispatchers.IO) {
                desk.what()
                app.healthDesk.trials.refresh()
            }
        }
    val actions =
        TrialActions(
            draft = { act { draft(it) }() },
            drop = act { drop() },
            start = act { start() },
            answer = { d, yes -> act { answer(d, yes) }() },
            rest = act { rest() },
            stop = act { stop() },
            extend = act { extend() },
            habit = { onAsk(context.getString(R.string.trial_habit_ask, trialName(context, it))) },
        )
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(stringResource(R.string.trial_title), leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            state?.let { s -> TrialBody(s, spread, { app.healthPrefs.tracked(it.metric) }, actions) } ?: loadingBlock()
        }
    }
}

@Composable
internal fun ColumnScope.TrialBody(
    s: TrialState,
    spread: Double?,
    tracked: (TrialOutcome) -> Boolean,
    act: TrialActions,
) {
    val running = s.running
    val draft = s.memory.draft
    val last = s.past.firstOrNull()
    when {
        running != null -> {
            Running(running, act)
            if (draft != null) MoneySection(stringResource(R.string.trial_next)) { MoneyLine(words { trialName(it, draft) }, stringResource(R.string.trial_next_waits), last = true) }
        }
        draft != null -> Setup(draft, s.today, spread ?: draft.outcome.spread, tracked(draft.outcome), act)
        last != null -> Over(last, act)
        else -> {
            MoneyHeadline(stringResource(R.string.trial_none))
            MoneyText(stringResource(R.string.trial_what))
        }
    }
    if (running == null && draft == null) {
        CpButton(stringResource(R.string.trial_new), { act.draft(TrialSetup()) }, Modifier.padding(top = Space.lg), primary = last == null)
    }
    val older = if (running == null && draft == null) s.past.drop(1) else s.past
    if (older.isNotEmpty()) {
        MoneySection(stringResource(R.string.trial_older)) {
            older.forEachIndexed { i, v -> MoneyLine(words { trialName(it, v.trial.setup) }, stringResource(shortVerdict(v)), last = i == older.lastIndex) }
        }
    }
}

private fun shortVerdict(v: TrialView): Int =
    when {
        v.trial.end == TrialEnd.DANGER -> R.string.trial_short_danger
        v.trial.end == TrialEnd.STOPPED -> R.string.trial_short_stopped
        else ->
            when (v.result?.verdict) {
                TrialVerdict.HELPED -> R.string.trial_short_helped
                TrialVerdict.WORSE -> R.string.trial_short_worse
                TrialVerdict.SAME -> R.string.trial_short_same
                else -> R.string.trial_short_unsure
            }
    }

// -- setting one up ------------------------------------------------------------------------------------------------

private enum class Word { WEEKS, CHANGE, WHEN, MEASURE }

@Composable
private fun wordOf(
    w: Word,
    s: TrialSetup,
): String {
    val c = LocalContext.current
    return when (w) {
        Word.WEEKS -> pluralStringResource(R.plurals.trial_weeks, s.weeks, s.weeks)
        Word.CHANGE ->
            c.getString(
                when (s.topic) {
                    TrialTopic.BEDTIME -> R.string.trial_i_bedtime
                    TrialTopic.WALK -> R.string.trial_i_walk
                    TrialTopic.WATER -> R.string.trial_i_water
                    TrialTopic.COFFEE -> R.string.trial_i_coffee
                },
                trialValue(c, s.topic, s.value),
            )
        Word.WHEN ->
            stringResource(
                if (s.outcome != TrialOutcome.PRESSURE) {
                    R.string.trial_every_day
                } else if (s.evening) {
                    R.string.trial_every_evening
                } else {
                    R.string.trial_every_morning
                },
            )
        Word.MEASURE ->
            stringResource(
                when (s.outcome) {
                    TrialOutcome.PRESSURE -> R.string.trial_i_pressure
                    TrialOutcome.PULSE -> R.string.trial_i_pulse
                    TrialOutcome.SLEEP -> R.string.trial_i_sleep
                },
            )
    }
}

/** The whole trial is one sentence; a tap on an underlined piece shows what else it can be. */
@Composable
private fun Setup(
    s: TrialSetup,
    today: LocalDate,
    spread: Double,
    tracked: Boolean,
    act: TrialActions,
) {
    var open by rememberSaveable { mutableStateOf(Word.CHANGE) }
    val c = Cp.colors
    val words = Word.entries.associateWith { wordOf(it, s) }
    val frame = stringResource(R.string.trial_sentence, "\u00010", "\u00011", "\u00012", "\u00013")
    val text =
        buildAnnotatedString {
            frame.split('\u0001').forEachIndexed { i, part ->
                if (i == 0) {
                    append(part)
                    return@forEachIndexed
                }
                val w = Word.entries[part[0].digitToInt()]
                val shown = words.getValue(w).let { if (length == 0) it.replaceFirstChar { f -> f.titlecase() } else it }
                val style = SpanStyle(color = if (w == open) c.accentText else c.labelPrimary, textDecoration = TextDecoration.Underline)
                withLink(LinkAnnotation.Clickable(w.name, TextLinkStyles(style)) { open = w }) { append(shown) }
                append(part.drop(1))
            }
        }
    Text(text, Modifier.padding(top = Space.md), style = MaterialTheme.typography.headlineSmall, color = c.labelSecondary)
    Choices(open, s, act.draft)
    MoneySection(stringResource(R.string.trial_reach_title)) {
        val reach = TrialMath.reach(s.weeks, spread)
        ReachBar(reach, s.outcome)
        val amount = words { trialAmount(it, s.outcome, reach) }
        MoneyText(
            when {
                s.weeks < 4 -> stringResource(R.string.trial_reach_two)
                else -> stringResource(if (s.weeks < 8) R.string.trial_reach_four else R.string.trial_reach_eight, amount)
            },
            Modifier.padding(top = Space.sm),
        )
    }
    MoneySection(stringResource(R.string.trial_rules_title), null) {
        MoneyText(stringResource(R.string.trial_rules))
        MoneyText(stringResource(if (s.topic == TrialTopic.WATER) R.string.trial_never_water else R.string.trial_never), Modifier.padding(top = Space.sm))
    }
    if (!tracked) MoneyNote(stringResource(R.string.trial_not_tracked))
    MoneyNote(stringResource(R.string.trial_ends, day(today.plusDays(s.weeks * Trial.WEEK))), Modifier.padding(top = Space.md))
    FlowRowOf {
        CpButton(stringResource(R.string.trial_start), act.start, enabled = tracked)
        CpButton(stringResource(R.string.trial_drop), act.drop, primary = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowOf(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = Space.md),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) { content() }
}

@Composable
private fun Choices(
    open: Word,
    s: TrialSetup,
    pick: (TrialSetup) -> Unit,
) {
    when (open) {
        Word.WEEKS -> FlowRowOf { TrialSetup.WEEKS.forEach { n -> CpFilterChip(s.weeks == n, { pick(s.copy(weeks = n)) }, pluralStringResource(R.plurals.trial_weeks, n, n)) } }
        Word.CHANGE -> {
            FlowRowOf {
                TrialTopic.entries.forEach { t ->
                    val name =
                        when (t) {
                            TrialTopic.BEDTIME -> R.string.trial_topic_bedtime
                            TrialTopic.WALK -> R.string.trial_topic_walk
                            TrialTopic.WATER -> R.string.trial_topic_water
                            TrialTopic.COFFEE -> R.string.trial_topic_coffee
                        }
                    CpFilterChip(s.topic == t, { pick(s.copy(topic = t, value = t.usual)) }, stringResource(name))
                }
            }
            FlowRowOf {
                s.topic.choices.forEach { v ->
                    val shown = words { trialValue(it, s.topic, v) }
                    val label =
                        when (s.topic) {
                            TrialTopic.WALK -> stringResource(R.string.trial_minutes, v)
                            TrialTopic.WATER -> stringResource(R.string.trial_litres, shown)
                            else -> shown
                        }
                    CpFilterChip(s.value == v, { pick(s.copy(value = v)) }, label)
                }
            }
        }
        Word.WHEN ->
            FlowRowOf {
                CpFilterChip(!s.evening, { pick(s.copy(evening = false)) }, stringResource(R.string.trial_every_morning))
                CpFilterChip(s.evening, { pick(s.copy(evening = true, outcome = TrialOutcome.PRESSURE)) }, stringResource(R.string.trial_every_evening))
            }
        Word.MEASURE ->
            FlowRowOf {
                TrialOutcome.entries.forEach { o ->
                    val name =
                        when (o) {
                            TrialOutcome.PRESSURE -> R.string.health_metric_blood_pressure
                            TrialOutcome.PULSE -> R.string.health_metric_pulse
                            TrialOutcome.SLEEP -> R.string.health_metric_sleep
                        }
                    CpFilterChip(s.outcome == o, { pick(s.copy(outcome = o, evening = s.evening && o == TrialOutcome.PRESSURE)) }, stringResource(name))
                }
            }
    }
}

private const val REACH_SPAN = 3

/** From nothing to a very large difference: the grey part is too small to be seen. */
@Composable
private fun ReachBar(
    reach: Double,
    outcome: TrialOutcome,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val left = measurer.measure(stringResource(R.string.trial_reach_not), small.copy(color = c.labelTertiary))
    val at = measurer.measure(words { trialAmount(it, outcome, reach) }, MaterialTheme.typography.titleSmall.copy(color = c.labelPrimary))
    val right = measurer.measure(stringResource(R.string.trial_reach_yes), small.copy(color = c.labelTertiary))
    Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height(52.dp).semantics(true) {}) {
        val y = 14.dp.toPx()
        val pen = 8.dp.toPx()
        // Four times what counts at all is as far as the line goes.
        val x = axis(reach, outcome.worth * REACH_SPAN, size.width).coerceIn(size.width * 0.25f, size.width * 0.8f)
        drawLine(c.borderStrong, Offset(pen / 2, y), Offset(size.width - pen / 2, y), pen, StrokeCap.Round)
        drawLine(c.success, Offset(x, y), Offset(size.width - pen / 2, y), pen, StrokeCap.Round)
        drawCircle(c.bgBase, 11.dp.toPx(), Offset(x, y))
        drawCircle(c.success, 8.dp.toPx(), Offset(x, y))
        val top = size.height - at.size.height
        val middle = (x - at.size.width / 2).coerceIn(0f, size.width - at.size.width)
        drawText(at, topLeft = Offset(middle, top))
        if (left.size.width + 8.dp.toPx() < middle) drawText(left, topLeft = Offset(0f, top))
        val end = size.width - right.size.width
        if (middle + at.size.width + 8.dp.toPx() < end) drawText(right, topLeft = Offset(end, top))
    }
}

// -- while it runs -------------------------------------------------------------------------------------------------

@Composable
private fun day(d: LocalDate): String = DateTimeFormatter.ofPattern("d MMMM", LocalConfiguration.current.locales[0]).format(d)

@Composable
private fun Running(
    v: TrialView,
    act: TrialActions,
) {
    val t = v.trial
    val number = v.day
    MoneyHeadline(
        when {
            number != null -> stringResource(R.string.trial_day, number) + " " + words { trialCue(it, t.setup, t.on(v.today)) }
            v.today < t.first -> stringResource(R.string.trial_begins, day(t.first))
            v.resumes != null -> stringResource(R.string.trial_resting, day(v.resumes!!))
            else -> stringResource(R.string.trial_last_reading)
        },
    )
    v.asked?.let { asked ->
        MoneyText(stringResource(R.string.trial_asked))
        FlowRowOf {
            CpButton(stringResource(R.string.trial_yes), { act.answer(asked, true) }, primary = false)
            CpButton(stringResource(R.string.trial_no), { act.answer(asked, false) }, primary = false)
        }
    }
    TrialCalendar(v)
    MoneyNote(stringResource(R.string.trial_calendar_note))
    MoneySection(stringResource(R.string.trial_opens, day(t.lastMeasured.plusDays(1)))) {
        MoneyText(stringResource(R.string.trial_no_peeking) + " " + pluralStringResource(R.plurals.trial_so_far, v.measured.size, v.measured.size))
    }
    FlowRowOf {
        if (number != null && t.rests < TrialDesk.RESTS) CpButton(stringResource(R.string.trial_rest), act.rest, primary = false)
        MoneyGo(stringResource(R.string.trial_stop), Modifier.padding(horizontal = Space.md), Cp.colors.labelSecondary, act.stop)
    }
}

private const val DAYS = 7

/** A row per week: full = measured as before, ring = measured with the change, dash = nothing written, small = still to come. */
@Composable
internal fun TrialCalendar(v: TrialView) {
    val c = Cp.colors
    val t = v.trial
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val label = MaterialTheme.typography.bodyMedium
    val new = measurer.measure(stringResource(R.string.trial_with), label.copy(color = c.success))
    val old = measurer.measure(stringResource(R.string.trial_before), label.copy(color = c.labelSecondary))
    val number = measurer.measure(v.day?.toString().orEmpty(), MaterialTheme.typography.labelMedium.copy(color = c.bgBase))
    // After a week off the weekdays may move; then the columns have no names.
    val named = t.starts.map { it.dayOfWeek }.distinct().size == 1
    val names =
        (0 until DAYS).map {
            measurer.measure(
                if (named) t.first.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale) else "",
                small.copy(color = c.labelTertiary),
            )
        }
    val desc = pluralStringResource(R.plurals.trial_so_far, v.measured.size, v.measured.size)
    val row = if (t.order.size > 4) 28 else 36
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height((24 + row * t.order.size).dp).semantics { contentDescription = desc }) {
        val left = max(new.size.width, old.size.width) + 12.dp.toPx()
        names.forEachIndexed { i, n -> drawText(n, topLeft = Offset(axis(i + 0.5f, DAYS, size.width, left) - n.size.width / 2, 0f)) }
        t.order.forEachIndexed { k, on ->
            val y = (24 + row * (k + 0.5f)).dp.toPx()
            val name = if (on) new else old
            drawText(name, topLeft = Offset(0f, y - name.size.height / 2))
            for (i in 0 until DAYS) {
                val d = t.starts[k].plusDays(i.toLong())
                val at = Offset(axis(i + 0.5f, DAYS, size.width, left), y)
                if (d == v.today) {
                    drawCircle(c.labelPrimary, 11.dp.toPx(), at)
                    drawText(number, topLeft = Offset(at.x - number.size.width / 2, at.y - number.size.height / 2))
                } else {
                    // Yesterday's effect may still be measured today.
                    day(on, d in v.measured, d.plusDays(t.setup.lag) < v.today, at, c)
                }
            }
        }
    }
}

private fun DrawScope.day(
    on: Boolean,
    measured: Boolean,
    over: Boolean,
    at: Offset,
    c: CpColors,
) {
    val r = 7.dp.toPx()
    val pen = 2.2.dp.toPx()
    when {
        measured && on -> drawCircle(c.success, r - pen / 2, at, style = Stroke(pen))
        measured -> drawCircle(c.accent, r, at)
        over -> drawLine(c.warn, Offset(at.x - r / 1.4f, at.y), Offset(at.x + r / 1.4f, at.y), pen, StrokeCap.Round)
        else -> drawCircle(c.labelTertiary, 2.dp.toPx(), at)
    }
}

// -- what came out -------------------------------------------------------------------------------------------------

@Composable
private fun Over(
    v: TrialView,
    act: TrialActions,
) {
    val s = v.trial.setup
    val name = words { trialName(it, s) }
    val r = v.result
    if (r == null) {
        val danger = v.trial.end == TrialEnd.DANGER
        MoneyHeadline(stringResource(if (danger) R.string.trial_danger else R.string.trial_stopped))
        MoneyText(if (danger) stringResource(R.string.trial_danger_why) else stringResource(R.string.trial_stopped_why, name))
        return
    }
    MoneyHeadline(
        when (r.verdict) {
            TrialVerdict.HELPED -> stringResource(R.string.trial_helped, name)
            TrialVerdict.WORSE -> stringResource(R.string.trial_worse, name)
            TrialVerdict.SAME -> stringResource(R.string.trial_same, name)
            TrialVerdict.UNSURE -> stringResource(R.string.trial_unsure)
        },
    )
    if (r.gap == TrialGap.FEW_DAYS) {
        MoneyText(stringResource(R.string.trial_few, TrialMath.LEAST_DAYS))
        TrialCalendar(v)
    } else {
        Compared(r, s)
        if (r.gap == TrialGap.NOT_DONE) MoneyText(stringResource(R.string.trial_not_done), Modifier.padding(top = Space.md))
    }
    val longer = r.verdict == TrialVerdict.UNSURE && r.gap == TrialGap.TOO_CLOSE && !v.trial.extended && v.trial.order.size <= 4
    if (longer) MoneyText(stringResource(R.string.trial_longer_why), Modifier.padding(top = Space.md))
    FlowRowOf {
        if (r.verdict == TrialVerdict.HELPED) CpButton(stringResource(R.string.trial_habit), { act.habit(s) })
        if (longer) CpButton(stringResource(R.string.trial_longer), act.extend)
    }
}

@Composable
private fun Compared(
    r: TrialResult,
    s: TrialSetup,
) {
    val means = listOf(r.before.average(), r.with.average()).map { normalText(s.outcome.metric, it, exact = true) }
    MoneyText(stringResource(R.string.trial_means, stringResource(trialLooksAt(s)), means[1], means[0]))
    TwinPlot(
        TwinSide(r.before, r.before.average(), stringResource(R.string.trial_before)),
        TwinSide(r.with, r.with.average(), stringResource(R.string.trial_with)),
        s.outcome.metric.key,
    )
    GapRuler(r, s.outcome)
    val edges = listOf(r.low, r.high).map { abs(it) }.sorted()
    val n = r.before.size + r.with.size
    val range =
        if (r.low > 0 || r.high < 0) {
            stringResource(R.string.trial_range, words { trialAmount(it, s.outcome, edges[0]) }, words { trialAmount(it, s.outcome, edges[1]) })
        } else {
            stringResource(R.string.trial_range_open, words { trialAmount(it, s.outcome, edges[1]) })
        }
    MoneyNote(range + " " + pluralStringResource(R.plurals.trial_days_behind, n, n))
    MoneyNote(stringResource(R.string.trial_not_blind))
}

/** Zero in the middle; the thick piece is where the real difference most likely lies. */
@Composable
private fun GapRuler(
    r: TrialResult,
    outcome: TrialOutcome,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall.copy(color = c.labelTertiary)
    val none = measurer.measure(stringResource(R.string.trial_no_difference), small)
    val less = measurer.measure(stringResource(R.string.trial_lower), small)
    val more = measurer.measure(stringResource(R.string.trial_higher), small)
    val color =
        when (r.verdict) {
            TrialVerdict.HELPED -> c.success
            TrialVerdict.WORSE -> c.warn
            else -> c.labelSecondary
        }
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(52.dp).semantics(true) {}) {
        val y = 14.dp.toPx()
        val span = maxOf(outcome.worth * REACH_SPAN, abs(r.low), abs(r.high))

        fun x(v: Double) = axis(v, span, size.width, size.width / 2).coerceIn(8.dp.toPx(), size.width - 8.dp.toPx())
        drawLine(c.borderStrong, Offset(0f, y), Offset(size.width, y), 1.4.dp.toPx())
        drawLine(c.labelTertiary, Offset(size.width / 2, 2.dp.toPx()), Offset(size.width / 2, 2 * y - 2.dp.toPx()), 1.6.dp.toPx())
        drawLine(color.copy(alpha = 0.45f), Offset(x(r.low), y), Offset(x(r.high), y), 8.dp.toPx(), StrokeCap.Round)
        drawCircle(c.bgBase, 9.dp.toPx(), Offset(x(r.diff), y))
        drawCircle(color, 7.dp.toPx(), Offset(x(r.diff), y))
        val top = size.height - none.size.height
        drawText(less, topLeft = Offset(0f, top))
        drawText(none, topLeft = Offset(size.width / 2 - none.size.width / 2, top))
        drawText(more, topLeft = Offset(size.width - more.size.width, top))
    }
}

// -- on Today ------------------------------------------------------------------------------------------------------

/** One row while a trial has something to say: today's part, a draft of the agent's or a result nobody looked at. */
@Composable
internal fun TrialRow(
    s: TrialState?,
    onOpen: () -> Unit,
) {
    val running = s?.running
    val draft = s?.memory?.draft
    val over = s?.past?.firstOrNull()?.trial
    val (title, detail) =
        when {
            running?.day != null -> stringResource(R.string.trial_row, running.day!!) to words { trialCue(it, running.trial.setup, running.trial.on(running.today)) }
            draft != null && s.memory.fresh -> stringResource(R.string.trial_row_draft) to words { trialName(it, draft) }
            running == null && over?.end == null && over?.seen == false -> stringResource(R.string.trial_over) to stringResource(R.string.trial_over_look)
            else -> return
        }
    GroupCard { Column(Modifier.padding(horizontal = Space.lg)) { MoneyLine(title, detail, onClick = onOpen, last = true) } }
}

/** The trial a finished one leaves on the doctor's page: what was tried and what came out, nothing about what it means. */
internal fun trialLine(
    c: Context,
    v: TrialView,
): String? {
    val r = v.result ?: return null
    if (r.gap == TrialGap.FEW_DAYS) return null
    val s = v.trial.setup
    val means = listOf(r.with.average(), r.before.average()).map { normalText(s.outcome.metric, it, exact = true) }
    val name = trialName(c, s)
    return c.resources.getQuantityString(R.plurals.trial_doctor, s.weeks, name, v.trial.order.size, c.getString(trialLooksAt(s)), means[0], means[1])
}
