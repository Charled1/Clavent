package dev.clavent.health.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.LabHistory
import dev.clavent.health.LabLine
import dev.clavent.health.LabResult
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One range over the results it was printed next to: [from] until [to] are indexes of the line's results. */
internal data class RangeSpan(
    val from: Int,
    val to: Int,
    val low: Double?,
    val high: Double?,
    val text: String,
)

/** Neighbouring results with the same range share one field; another laboratory's range starts a new one. */
internal fun rangeSpans(line: LabLine): List<RangeSpan> {
    val out = mutableListOf<RangeSpan>()
    line.results.forEachIndexed { i, r ->
        val last = out.lastOrNull()
        if (last != null && last.low == r.low && last.high == r.high) out[out.lastIndex] = last.copy(to = i) else out += RangeSpan(i, i, r.low, r.high, r.rangeText)
    }
    return out
}

private const val YEAR_DAYS = 365.25
private const val DAY_MS = 86_400_000.0

/** Whole years between the first and the last result. */
internal fun yearsOf(line: LabLine): Int = ((line.last.takenAt - line.results.first().takenAt) / DAY_MS / YEAR_DAYS + 0.25).toInt()

private fun month(zone: ZoneId) = { t: Long -> Instant.ofEpochMilli(t).atZone(zone).monthValue }

/** One test over the years (ADR-0113): each result against the range its own laboratory printed. */
@Composable
internal fun LabPage(
    line: LabLine,
    zone: ZoneId,
    questions: List<String>,
    onQuestion: (String, Boolean) -> Unit,
    onDoctor: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(line.name, leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) })
        Column(Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            LabBody(line, zone, questions, onQuestion, onDoctor)
        }
    }
}

@Composable
internal fun LabBody(
    line: LabLine,
    zone: ZoneId,
    questions: List<String>,
    onQuestion: (String, Boolean) -> Unit,
    onDoctor: () -> Unit,
) {
    val seasons = LabHistory.winterLower(line, month(zone))
    val n = line.results.size
    val years = yearsOf(line)
    val head =
        if (years >= 2) pluralStringResource(R.plurals.health_lab_years, n, years, n) else pluralStringResource(R.plurals.health_lab_count, n, n)
    MoneyHeadline(if (seasons) head + " " + stringResource(R.string.health_lab_winter) else head)
    MoneyText(lately(line))
    if (n > 1) {
        LabChart(line, zone, seasons)
        if (seasons) Seasons()
    }
    MoneyNote(rangeNote(line))
    Asking(line, seasons, questions, onQuestion, onDoctor)
}

private fun shown(r: LabResult) = (r.valueText + " " + r.unit).trim()

/** The last result, the one before it, and nothing about what they mean. */
@Composable
private fun lately(line: LabLine): String {
    val day = DateTimeFormatter.ofPattern("d MMMM yyyy", LocalConfiguration.current.locales[0])
    val on = { r: LabResult -> day.format(Instant.ofEpochMilli(r.takenAt).atZone(ZoneId.systemDefault())) }
    val last = stringResource(R.string.health_lab_last, shown(line.last), on(line.last))
    val before = line.results.dropLast(1).lastOrNull() ?: return last
    return last + " " + stringResource(R.string.health_lab_before, before.valueText)
}

@Composable
private fun rangeNote(line: LabLine): String {
    val spans = rangeSpans(line).filter { it.low != null || it.high != null }
    val last = line.last
    if (spans.isEmpty()) return stringResource(R.string.health_lab_no_range)
    val side =
        when (last.side()) {
            -1 -> R.string.health_lab_last_below
            1 -> R.string.health_lab_last_above
            0 -> R.string.health_lab_last_inside
            else -> null
        }?.let { " " + stringResource(it, last.valueText, last.rangeText) }.orEmpty()
    // The same number may lie inside one laboratory's range and outside another's.
    val other = spans.dropLast(1).lastOrNull { it.low != last.low || it.high != last.high }
    val moved = other != null && last.copy(low = other.low, high = other.high).side() != last.side()
    val field = if (line.results.size > 1) stringResource(R.string.health_lab_field) else ""
    return (field + side + if (moved) " " + stringResource(R.string.health_lab_other_range, other!!.text) else "").trim()
}

@Composable
private fun Seasons() {
    val c = Cp.colors
    Row(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
        listOf(R.string.health_lab_in_winter to true, R.string.health_lab_in_summer to false).forEach { (name, winter) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Canvas(Modifier.size(12.dp)) { dot(winter, center, size.minDimension / 2, c) }
                Text(stringResource(name), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
        }
    }
}

private fun DrawScope.dot(
    full: Boolean,
    at: Offset,
    r: Float,
    c: CpColors,
) {
    if (full) {
        drawCircle(c.accent, r, at)
    } else {
        val pen = 2.4.dp.toPx()
        drawCircle(c.bgBase, r, at)
        drawCircle(c.warn, r - pen / 2, at, style = Stroke(pen))
    }
}

/** What the vertical axis shows: the results, and a range's edge only where it does not squeeze them flat. */
internal fun labScale(line: LabLine): ClosedFloatingPointRange<Double> {
    val values = line.results.mapNotNull { it.value }
    val lo = values.min()
    val hi = values.max()
    val room = maxOf(hi - lo, kotlin.math.abs(hi) * 0.3, 1e-9)
    val edges = line.results.flatMap { listOfNotNull(it.low, it.high) }.filter { it in lo - room..hi + room }
    return (edges + lo).min() - room * 0.25..(edges + hi).max() + room * 0.25
}

@Composable
private fun LabChart(
    line: LabLine,
    zone: ZoneId,
    seasons: Boolean,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val strong = MaterialTheme.typography.titleSmall.copy(color = c.labelPrimary)
    val results = line.results
    val values = results.map { measurer.measure(it.valueText, strong) }
    val spans = rangeSpans(line)
    val ranges = spans.map { s -> s.text.takeIf { it.isNotEmpty() }?.let { measurer.measure(it, small.copy(color = c.labelSecondary)) } }
    val labs = spans.map { s -> results[s.to].source.takeIf { it.isNotEmpty() }?.let { measurer.measure(it, small.copy(color = c.labelTertiary)) } }
    val date = DateTimeFormatter.ofPattern(if (yearsOf(line) >= 1) "yyyy" else "MMM yyyy", LocalConfiguration.current.locales[0])
    val ends = listOf(results.first(), results.last()).map { measurer.measure(date.format(Instant.ofEpochMilli(it.takenAt).atZone(zone)), small.copy(color = c.labelTertiary)) }
    val scale = labScale(line)
    val desc = pluralStringResource(R.plurals.health_lab_desc, results.size, results.size, results.joinToString { it.valueText })
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(248.dp).semantics { contentDescription = desc }) {
        val under = (labs.maxOfOrNull { it?.size?.height ?: 0 } ?: 0) + ends[0].size.height + 12.dp.toPx()
        val foot = size.height - under
        val side = 18.dp.toPx()
        val span = (results.last().takenAt - results.first().takenAt).toFloat()

        fun x(i: Int): Float {
            // Results of one week would lie on top of each other on a time axis.
            val at = if (span < CLOSE_MS) i / (results.size - 1f) else (results[i].takenAt - results.first().takenAt) / span
            return side + at * (size.width - 2 * side)
        }

        fun y(v: Double) = (foot * (1 - (v - scale.start) / (scale.endInclusive - scale.start))).toFloat().coerceIn(0f, foot)
        spans.forEachIndexed { k, s ->
            val left = if (s.from == 0) 0f else (x(s.from - 1) + x(s.from)) / 2
            val right = if (s.to == results.lastIndex) size.width else (x(s.to) + x(s.to + 1)) / 2
            if (s.low != null || s.high != null) {
                val top = s.high?.let(::y) ?: 0f
                val bottom = s.low?.let(::y) ?: foot
                drawRect(c.accent.copy(alpha = 0.16f), Offset(left, top), Size(right - left, bottom - top))
                ranges[k]?.let { t -> fit(t, left, right, (top + 4.dp.toPx()).coerceAtMost(foot - t.size.height)) }
            }
            if (k > 0) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx()))
                drawLine(c.labelTertiary, Offset(left, 0f), Offset(left, foot), 1.2.dp.toPx(), pathEffect = dash)
            }
            labs[k]?.let { t -> fit(t, left, right, foot + 4.dp.toPx()) }
        }
        val points = results.mapIndexed { i, r -> Offset(x(i), y(r.value ?: 0.0)) }
        points.zipWithNext { a, b -> drawLine(c.borderStrong, a, b, 1.8.dp.toPx()) }
        points.forEachIndexed { i, p ->
            drawCircle(c.bgBase, 9.dp.toPx(), p)
            dot(!seasons || LabHistory.winter(month(zone)(results[i].takenAt)), p, 6.5.dp.toPx(), c)
            // Above a peak, under a valley: the line never runs through the number.
            val lower = listOfNotNull(points.getOrNull(i - 1), points.getOrNull(i + 1)).all { it.y <= p.y }
            val t = values[i]
            val top = if (lower && p.y + t.size.height + 12.dp.toPx() < foot) p.y + 10.dp.toPx() else (p.y - t.size.height - 10.dp.toPx()).coerceAtLeast(0f)
            drawText(t, topLeft = Offset((p.x - t.size.width / 2).coerceIn(0f, size.width - t.size.width), top))
        }
        val bottom = size.height - ends[0].size.height
        drawText(ends[0], topLeft = Offset(0f, bottom))
        drawText(ends[1], topLeft = Offset(size.width - ends[1].size.width, bottom))
    }
}

private const val CLOSE_MS = 7 * 86_400_000f

/** A word that does not fit between its two edges is left out; the sentences below say it anyway. */
private fun DrawScope.fit(
    t: TextLayoutResult,
    left: Float,
    right: Float,
    top: Float,
) {
    val gap = 6.dp.toPx()
    if (t.size.width + 2 * gap <= right - left) drawText(t, topLeft = Offset(left + gap, top))
}

/** Questions the records themselves raise; the doctor answers them, not the phone. */
@Composable
private fun offered(
    line: LabLine,
    seasons: Boolean,
): List<String> =
    listOfNotNull(
        if (seasons) R.string.health_ask_season else null,
        if (line.ranges > 1) R.string.health_ask_ranges else null,
        if (line.outside) R.string.health_ask_outside else null,
        R.string.health_ask_next,
    ).map { stringResource(it, line.name) }

@Composable
private fun Asking(
    line: LabLine,
    seasons: Boolean,
    questions: List<String>,
    onQuestion: (String, Boolean) -> Unit,
    onDoctor: () -> Unit,
) {
    val offered = offered(line, seasons)
    val all = offered + questions.filter { it !in offered }
    MoneySection(stringResource(R.string.health_ask_title), stringResource(R.string.health_ask_note)) {
        all.forEachIndexed { i, q -> Question(q, q in questions, last = i == all.lastIndex) { onQuestion(q, it) } }
        var own by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(own, { own = it }, Modifier.fillMaxWidth().padding(top = Space.md), label = { Text(stringResource(R.string.health_ask_own)) })
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            CpButton(stringResource(R.string.health_ask_add), {
                onQuestion(own.trim(), true)
                own = ""
            }, enabled = own.isNotBlank(), primary = false)
            MoneyGo(stringResource(R.string.health_ask_page), Modifier, onClick = onDoctor)
        }
    }
}

@Composable
private fun Question(
    text: String,
    on: Boolean,
    last: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Canvas(Modifier.size(20.dp)) {
            val r = size.minDimension / 2
            drawCircle(if (on) c.accent else c.labelTertiary, r - 1.dp.toPx(), style = Stroke(1.8.dp.toPx()))
            if (on) drawCircle(c.accent, r - 5.dp.toPx())
        }
        Text(text, Modifier.weight(1f).padding(vertical = Space.sm), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
    }
    if (!last) HorizontalDivider(color = c.border)
}
