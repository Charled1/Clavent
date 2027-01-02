package dev.clavent.health.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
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
import dev.clavent.health.FoundNews
import dev.clavent.health.FoundState
import dev.clavent.health.HealthFinder
import dev.clavent.health.HealthMetric
import dev.clavent.health.TrialSetup
import dev.clavent.signal.Move
import dev.clavent.signal.PairDays
import dev.clavent.signal.Pairing
import dev.clavent.signal.Stats
import dev.clavent.signal.Twice
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// -- words ---------------------------------------------------------------------------------------------------------

/** The days a pair is told by: the short, idle or dry ones, and the stressed ones. */
private class CauseWords(
    val after: Int,
    val named: Int,
    val other: Int,
    val namedIsHigh: Boolean = false,
)

private val CAUSES =
    mapOf(
        "sleep" to CauseWords(R.string.health_after_short_nights, R.string.health_short_night, R.string.health_long_night),
        "steps" to CauseWords(R.string.health_after_idle_days, R.string.health_idle_day, R.string.health_active_day),
        "water" to CauseWords(R.string.health_after_dry_days, R.string.health_dry_day, R.string.health_wet_day),
        HealthFinder.STRESS to CauseWords(R.string.health_after_stress, R.string.health_stress_day, R.string.health_calm_day, namedIsHigh = true),
    )

private val EFFECTS =
    mapOf(
        "blood_pressure" to (R.string.health_link_pressure_up to R.string.health_link_pressure_down),
        "pulse" to (R.string.health_link_pulse_up to R.string.health_link_pulse_down),
        "sleep" to (R.string.health_link_sleep_up to R.string.health_link_sleep_down),
        HealthFinder.STRESS to (R.string.health_link_stress_up to R.string.health_link_stress_down),
    )

private fun PairDays.words() = CAUSES.getValue(pairing.cause)

/** The effect on the days the sentence begins with. */
internal fun PairDays.named(): List<Double> = if (words().namedIsHigh) high else low

internal fun PairDays.other(): List<Double> = if (words().namedIsHigh) low else high

private const val SLEEP_ROUND = 5

@Composable
internal fun linkSentence(l: PairDays): String {
    val by = Stats.median(l.named()) - Stats.median(l.other())
    val sleep = l.pairing.effect == HealthMetric.SLEEP.key
    val n = if (sleep) (abs(by) / SLEEP_ROUND).roundToInt() * SLEEP_ROUND else abs(by).roundToInt()
    val amount =
        when {
            n == 0 -> stringResource(R.string.health_link_a_little)
            sleep -> stringResource(R.string.health_link_minutes, n)
            else -> stringResource(R.string.health_link_about, n)
        }
    val (up, down) = EFFECTS.getValue(l.pairing.effect)
    return stringResource(if (by > 0) up else down, stringResource(l.words().after), amount)
}

@Composable
private fun moveSentence(m: Move): String {
    val metric = HealthMetric.byKey(m.key) ?: return ""
    val u = metric.shownUnit()
    return stringResource(R.string.health_moved, stringResource(ownName(metric)), normalText(metric, m.before) + u, normalText(metric, m.after) + u)
}

/** Steps and sleep say their unit themselves; a bare "ml" or "mmHg" next to a number helps nobody but the water. */
private fun HealthMetric.shownUnit() = if (this == HealthMetric.WATER) " $unit" else ""

@Composable
private fun seriesName(key: String): String = HealthMetric.byKey(key)?.let { stringResource(HEALTH_METRIC_LABELS.getValue(it)) } ?: stringResource(R.string.health_series_stress)

@Composable
private fun pairName(p: Pairing): String = stringResource(R.string.health_pair, seriesName(p.cause), seriesName(p.effect).lowercase(LocalConfiguration.current.locales[0]))

/** A hidden entry is a pair or a "move:…". */
@Composable
private fun foundName(key: String): String = Twice.PAIRS.firstOrNull { it.key == key }?.let { pairName(it) } ?: seriesName(key.removePrefix("move:"))

// -- the page ------------------------------------------------------------------------------------------------------

@Composable
internal fun FoundPage(
    app: ClaventApp,
    onTrial: () -> Unit,
    onBack: () -> Unit,
) {
    val finder = app.healthDesk.finder
    val version by finder.version.collectAsState()
    val state by produceState<FoundState?>(null, version) { value = withContext(Dispatchers.IO) { runCatching { finder.state() }.getOrNull() } }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(stringResource(R.string.health_found), leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            state?.let { s ->
                FoundBody(s, finder::hide, finder::show) { setup ->
                    // A running one is never touched; the draft waits its turn.
                    app.healthDesk.trials.desk.draft(setup)
                    onTrial()
                }
                MoneySection(stringResource(R.string.trial_title)) { MoneyLine(stringResource(R.string.trial_row_page), onClick = onTrial, last = true) }
            } ?: loadingBlock()
        }
    }
}

@Composable
internal fun ColumnScope.FoundBody(
    s: FoundState,
    onHide: (String) -> Unit,
    onShow: (String) -> Unit,
    onTry: (TrialSetup) -> Unit = {},
) {
    if (s.quiet) MoneyHeadline(stringResource(quietWord(s)))
    s.links.forEach { l ->
        MoneyHeadline(linkSentence(l))
        TwinView(l)
        MoneyNote(splitNote(l))
        MoneyText(stringResource(R.string.health_link_not_cause), Modifier.padding(top = Space.md))
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            trialOf(l.pairing)?.let { setup -> CpButton(stringResource(R.string.trial_try), { onTry(setup) }) }
            MoneyGo(stringResource(R.string.health_found_hide), Modifier, color = Cp.colors.labelSecondary) { onHide(l.pairing.key) }
        }
        MoneySection(stringResource(R.string.health_found_days), pluralStringResource(R.plurals.health_found_days_note, l.days.size, l.days.size)) { DayDots(l.days, s.today) }
    }
    s.moves.forEach { m ->
        if (s.links.isNotEmpty()) Spacer(Modifier.height(Space.xl))
        MoneyHeadline(moveSentence(m))
        MoneyText(stringResource(R.string.health_moved_why))
        MoneyGo(stringResource(R.string.health_found_hide), Modifier, color = Cp.colors.labelSecondary) { onHide("move:${m.key}") }
    }
    Unknown(s)
    if (s.nothing.isNotEmpty()) {
        MoneySection(stringResource(R.string.health_found_nothing)) {
            s.nothing.forEach { (p, n) -> MoneyText(pluralStringResource(R.plurals.health_found_pair_days, n, pairName(p), n)) }
        }
    }
    if (s.hidden.isNotEmpty()) {
        MoneySection(stringResource(R.string.health_found_hidden)) {
            s.hidden.forEachIndexed { i, key ->
                MoneyLine(foundName(key), action = stringResource(R.string.health_found_show), onAction = { onShow(key) }, last = i == s.hidden.lastIndex)
            }
        }
    }
}

private fun quietWord(s: FoundState): Int =
    when {
        s.waiting.isNotEmpty() -> R.string.health_found_quiet_waiting
        s.nothing.isNotEmpty() -> R.string.health_found_quiet_nothing
        else -> R.string.health_found_quiet_few
    }

@Composable
private fun splitNote(l: PairDays): String {
    val metric = HealthMetric.byKey(l.pairing.cause)
    val at = if (metric == null) l.middle.roundToInt().toString() else normalText(metric, l.middle) + metric.shownUnit()
    return stringResource(R.string.health_link_split, stringResource(l.words().named), stringResource(l.words().other), at)
}

private const val FEW_SHOWN = 3

@Composable
private fun Unknown(s: FoundState) {
    if (s.waiting.isEmpty() && s.few.isEmpty()) return
    MoneySection(stringResource(R.string.health_found_unknown)) {
        val few = s.few.take(FEW_SHOWN)
        s.waiting.forEachIndexed { i, p ->
            MoneyLine(pairName(p), stringResource(R.string.health_found_waiting), last = few.isEmpty() && i == s.waiting.lastIndex)
        }
        few.forEachIndexed { i, (p, n) ->
            MoneyLine(pairName(p), pluralStringResource(R.plurals.health_found_need, n, n, Twice.MIN_DAYS), last = true)
            NeedDots(n)
        }
        val rest = s.few.size - few.size
        if (rest > 0) MoneyNote(pluralStringResource(R.plurals.health_found_more, rest, rest), Modifier.padding(top = Space.sm))
    }
}

/** What Today says about the page: the newest finding, or nothing that would need reading. */
@Composable
internal fun FoundRow(
    news: FoundNews?,
    onOpen: () -> Unit,
) {
    val detail = news?.link?.let { linkSentence(it) } ?: news?.move?.let { moveSentence(it) } ?: stringResource(R.string.health_found_row)
    GroupCard {
        Column(Modifier.padding(horizontal = Space.lg)) {
            MoneyLine(stringResource(R.string.health_found), detail, onClick = onOpen, last = true)
        }
    }
}

// -- drawings ------------------------------------------------------------------------------------------------------

/** One step of the shared ruler: how many days of the named and of the other kind lie there. */
internal data class TwinRow(
    val named: Int,
    val other: Int,
)

/** Both groups on one ruler, from [start] up in steps of [step]. */
internal data class Twin(
    val start: Double,
    val step: Double,
    val rows: List<TwinRow>,
) {
    /** The place of [v], counted in rows from the bottom. */
    fun at(v: Double) = (v - start) / step

    val widest: Int get() = rows.maxOf { maxOf(it.named, it.other) }
}

private const val MOST_ROWS = 18

private fun ruler(effect: String): Double =
    when (effect) {
        HealthMetric.SLEEP.key -> 15.0
        HealthFinder.STRESS -> 1.0
        else -> 2.0
    }

internal fun twinOf(
    a: List<Double>,
    b: List<Double>,
    effect: String,
): Twin {
    val all = a + b
    val base = ruler(effect)
    // One wild day must not squeeze the others flat, and never more rows than there is room for.
    val step = base * maxOf(1.0, ceil((all.max() - all.min()) / base / MOST_ROWS))
    val start = floor(all.min() / step) * step
    val n = ((all.max() - start) / step).toInt() + 1

    fun count(v: List<Double>) = IntArray(n).also { c -> v.forEach { c[((it - start) / step).toInt().coerceAtMost(n - 1)]++ } }
    val left = count(a)
    val right = count(b)
    return Twin(start, step, List(n) { TwinRow(left[it], right[it]) })
}

@Composable
private fun TwinView(l: PairDays) =
    TwinPlot(
        TwinSide(l.named(), Stats.median(l.named()), stringResource(l.words().named)),
        TwinSide(l.other(), Stats.median(l.other()), stringResource(l.words().other)),
        l.pairing.effect,
    )

/** One kind of days, its [middle] and what it is called. */
internal class TwinSide(
    val days: List<Double>,
    val middle: Double,
    val name: String,
)

/** Two kinds of days back to back; the thick piece between them is the difference of their middles. */
@Composable
internal fun TwinPlot(
    a: TwinSide,
    b: TwinSide,
    effect: String,
) {
    val c = Cp.colors
    val t = twinOf(a.days, b.days, effect)
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val strong = MaterialTheme.typography.titleMedium.copy(color = c.labelPrimary)
    val mids = listOf(a.middle, b.middle)
    val metric = HealthMetric.byKey(effect)
    val texts = mids.map { v -> metric?.let { normalText(it, v) } ?: v.roundToInt().toString() }
    val values = texts.map { measurer.measure(it, strong) }
    val heads = listOf(a.name, b.name).map { measurer.measure(it, small.copy(color = c.labelSecondary)) }
    val counts =
        listOf(a.days.size, b.days.size).map { n -> measurer.measure(pluralStringResource(R.plurals.health_days, n, n), small.copy(color = c.labelTertiary)) }
    val desc = "${a.name} ${texts[0]}, ${b.name} ${texts[1]}"
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(256.dp).semantics { contentDescription = desc }) {
        val mid = size.width / 2
        val gap = 14.dp.toPx()
        val top = heads[0].size.height + 8.dp.toPx()
        val foot = size.height - counts[0].size.height - 8.dp.toPx()
        // Half a row of air at both ends, so a median on the edge keeps its number inside.
        val row = (foot - top) / (t.rows.size + 1)
        val room = mid - gap - values.maxOf { it.size.width } - 8.dp.toPx()
        val r = minOf(row / 2 - 0.6.dp.toPx(), 4.6.dp.toPx(), room / t.widest / 2 - 0.6.dp.toPx())
        val pitch = 2 * r + 1.6.dp.toPx()

        fun y(rows: Double) = axis(rows + 0.5, t.rows.size + 1, top, foot)
        drawLine(c.borderStrong, Offset(mid, top), Offset(mid, foot), 1.4.dp.toPx())
        val levels = mids.map { y(t.at(it)) }
        drawLine(c.labelPrimary, Offset(0f, levels[0]), Offset(mid, levels[0]), 1.4.dp.toPx())
        drawLine(c.labelPrimary, Offset(mid, levels[1]), Offset(size.width, levels[1]), 1.4.dp.toPx())
        t.rows.forEachIndexed { i, day ->
            val at = y(i + 0.5)
            repeat(day.named) { k ->
                val p = Offset(mid - gap - pitch * k, at)
                drawCircle(c.bgBase, r + 1.dp.toPx(), p)
                drawCircle(c.accent, r, p)
            }
            repeat(day.other) { k ->
                val p = Offset(mid + gap + pitch * k, at)
                val pen = minOf(1.8.dp.toPx(), r / 2)
                drawCircle(c.bgBase, r + 1.dp.toPx(), p)
                drawCircle(c.success, r - pen / 2, p, style = Stroke(pen))
            }
        }
        drawLine(c.labelPrimary, Offset(mid, levels[0]), Offset(mid, levels[1]), 4.dp.toPx(), StrokeCap.Round)
        values.forEachIndexed { i, v ->
            drawText(v, topLeft = Offset(if (i == 0) 0f else size.width - v.size.width, (levels[i] - v.size.height - 2.dp.toPx()).coerceAtLeast(0f)))
        }
        listOf(heads to 0f, counts to size.height - counts[0].size.height).forEach { (words, at) ->
            drawText(words[0], topLeft = Offset((mid - gap - words[0].size.width).coerceAtLeast(0f), at))
            drawText(words[1], topLeft = Offset(mid + gap, at))
        }
    }
}

private const val DOTS_A_ROW = 28

/** Every day of the last twelve weeks; the large ones are the days the sentence stands on. */
@Composable
private fun DayDots(
    days: List<LocalDate>,
    today: LocalDate,
) {
    val c = Cp.colors
    val used = days.map { (Twice.WINDOW - ChronoUnit.DAYS.between(it, today)).toInt() }.toSet()
    val desc = pluralStringResource(R.plurals.health_days, days.size, days.size)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height(50.dp).semantics { contentDescription = desc }) {
        val step = size.width / DOTS_A_ROW
        for (i in 0 until Twice.WINDOW.toInt()) {
            val at = Offset(axis(i % DOTS_A_ROW + 0.5f, DOTS_A_ROW, size.width), axis(i / DOTS_A_ROW + 0.5f, Twice.WINDOW / DOTS_A_ROW, size.height))
            if (i in used) drawCircle(c.accent, minOf(step / 2 - 1.dp.toPx(), 4.6.dp.toPx()), at) else drawCircle(c.labelTertiary, 1.6.dp.toPx(), at)
        }
    }
}

@Composable
private fun NeedDots(have: Int) {
    val c = Cp.colors
    Canvas(Modifier.padding(bottom = Space.md).width((Twice.MIN_DAYS * 7 + 4).dp).height(8.dp)) {
        val step = 7.dp.toPx()
        val r = 2.6.dp.toPx()
        for (i in 0 until Twice.MIN_DAYS) {
            val at = Offset(r + step * i, size.height / 2)
            if (i < have) drawCircle(c.accent, r, at) else drawCircle(c.labelTertiary, r - 0.6.dp.toPx(), at, style = Stroke(1.2.dp.toPx()))
        }
    }
}
