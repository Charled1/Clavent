package dev.clavent.budget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.money.CategoryStory
import dev.clavent.money.CategoryUse
import dev.clavent.money.Decision
import dev.clavent.money.PaydayPlan
import dev.clavent.money.WayView
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/** Each category's bar with a tick at what is usual by this day; what goes over the tick is a second colour and said in words. */
@Composable
internal fun CategoryBars(
    items: List<CategoryUse>,
    name: @Composable (String) -> String,
    look: MoneyLook,
    onOpen: (String) -> Unit,
) {
    val c = Cp.colors
    val most = items.maxOfOrNull { maxOf(it.spent, it.usual ?: 0) }?.coerceAtLeast(1) ?: return
    items.forEach { use ->
        val label = name(use.name)
        val usual = use.usual?.takeIf { it > 0 }
        val over = use.over > 0 && usual != null
        val spoken =
            when {
                over -> stringResource(R.string.money_cat_over, label, look.lira(use.spent), look.lira(use.over))
                usual != null -> stringResource(R.string.money_cat_usual, label, look.lira(use.spent), look.lira(usual))
                else -> stringResource(R.string.money_cat_plain, label, look.lira(use.spent))
            }
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(use.name) }.padding(vertical = Space.sm)
                .semantics(mergeDescendants = true) { contentDescription = spoken },
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(
                    label,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(look.lira(use.spent), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            }
            Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                val h = 8.dp.toPx()
                val top = (size.height - h) / 2
                val r = CornerRadius(h / 2)

                fun w(v: Long) = axis(v, most, size.width)
                drawRoundRect(c.bgModule, Offset(0f, top), Size(size.width, h), r)
                val solid = if (over) w(usual ?: 0) else w(use.spent)
                if (solid > 0) drawRoundRect(c.accent, Offset(0f, top), Size(solid.coerceAtLeast(h), h), r)
                if (over) {
                    val from = solid + 2.dp.toPx()
                    drawRoundRect(c.warn, Offset(from, top), Size((w(use.spent) - from).coerceAtLeast(h / 2), h), r)
                }
                if (usual != null) {
                    val at = w(usual).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                    drawLine(c.labelPrimary, Offset(at, 0f), Offset(at, size.height), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
    }
}

/** Thirty dots, a month: the ones the fund already pays for are full. */
@Composable
internal fun FreedomDots(days: Double) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(vertical = Space.md).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        repeat(2) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                repeat(HALF_MONTH) { i ->
                    val part = axis(days, 1, 1f, origin = row * HALF_MONTH + i, clip = true)
                    Canvas(Modifier.size(15.dp)) {
                        drawCircle(c.bgModule)
                        drawCircle(c.borderStrong, size.minDimension / 2 - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                        if (part > 0f) drawArc(c.success, -90f, 360f * part, true)
                    }
                }
            }
        }
    }
}

private const val HALF_MONTH = 15

/** Where the money waits until the next pay: saving at the bottom, then what waits in the fund, then the account. */
@Composable
internal fun PlanChart(
    plan: PaydayPlan,
    look: MoneyLook,
    pay: String,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val fund = plan.days.any { it.fund > 0 }
    val spoken = stringResource(R.string.money_plan_spoken, look.lira(plan.days.firstOrNull()?.fund ?: 0), look.lira(plan.days.lastOrNull()?.fund ?: 0))
    Column(Modifier.fillMaxWidth().padding(top = Space.sm)) {
        Canvas(Modifier.fillMaxWidth().height(184.dp).clearAndSetSemantics { contentDescription = spoken }) {
            val floor = size.height - 24.dp.toPx()
            val top = 6.dp.toPx()
            val whole = plan.days.map { it.fund.coerceAtLeast(0) + it.account.coerceAtLeast(0) }
            val most = whole.maxOrNull()?.coerceAtLeast(1) ?: 1
            val n = plan.days.size.coerceAtLeast(1)

            fun x(i: Int) = axis(i, n, size.width)

            fun y(v: Long) = axis(v, most, top, floor)
            val saved = whole.map { minOf(it, plan.saving.coerceAtLeast(0)) }
            val waits = plan.days.mapIndexed { i, d -> maxOf(saved[i], d.fund.coerceAtLeast(0)) }

            fun steps(v: List<Long>) = v.flatMapIndexed { i, a -> listOf(Offset(x(i), y(a)), Offset(x(i + 1), y(a))) }

            fun layer(
                low: List<Long>,
                high: List<Long>,
                color: Color,
                alpha: Float = 1f,
            ) = drawPath(areaPath(steps(high), steps(low)), color, alpha)
            layer(plan.days.map { 0L }, saved, c.success)
            layer(saved, waits, c.accent, WAITING)
            layer(waits, whole, c.accent)
            val y = size.height - 8.dp.toPx()
            label(measurer, look.short(plan.start), small, Offset(0f, y))
            label(measurer, pay, small, Offset(size.width, y), 1f)
        }
        MoneyKey(
            listOfNotNull(
                (c.success to stringResource(R.string.money_key_saving)).takeIf { plan.saving > 0 },
                (c.accent.copy(alpha = WAITING) to stringResource(R.string.money_key_fund)).takeIf { fund },
                c.accent to stringResource(R.string.money_key_account),
            ),
        )
    }
}

private const val WAITING = 0.42f

/** The three ways over the coming months; the chosen one in full, the others as a thin memory. */
@Composable
internal fun DecisionChart(
    decision: Decision,
    chosen: WayView,
    colors: List<Color>,
    look: MoneyLook,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val tight = chosen.points.minByOrNull { it.low }
    val spoken = tight?.let { stringResource(R.string.money_decision_tight, look.day(it.day), look.about(it.low), look.about(it.high)) }.orEmpty()
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(196.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val floor = size.height - 26.dp.toPx()
        val pad = 8.dp.toPx()
        val all = decision.ways.flatMap { w -> w.points.map { it.mid / KURUS } } + chosen.points.flatMap { listOf(it.low / KURUS, it.high / KURUS) }
        val scale = MoneyScale(all, 10.dp.toPx(), floor)
        val n = (decision.ways.maxOf { it.points.size } - 1).coerceAtLeast(1)

        fun x(i: Int) = axis(i, n, size.width - pad, pad)
        val zero = scale.y(0.0)
        drawLine(c.borderStrong, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx(), pathEffect = dash(3f, 5f))
        val main = decision.ways.indexOfFirst { it.way == chosen.way }.coerceAtLeast(0)
        drawPath(
            areaPath(
                chosen.points.mapIndexed { i, p -> Offset(x(i), scale.y(p.high / KURUS)) },
                chosen.points.mapIndexed { i, p -> Offset(x(i), scale.y(p.low / KURUS)) },
            ),
            colors[main],
            alpha = FAN,
        )
        decision.ways.forEachIndexed { k, w ->
            val path = linePath(w.points.mapIndexed { i, p -> Offset(x(i), scale.y(p.mid / KURUS)) })
            val stroke = Stroke((if (k == main) 3 else 2).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, colors[k], alpha = if (k == main) 1f else 0.45f, style = stroke)
        }
        val y = size.height - 8.dp.toPx()
        chosen.points.forEachIndexed { i, p ->
            val side =
                if (i == 0) {
                    0f
                } else if (i == n) {
                    1f
                } else {
                    0.5f
                }
            if (i % 2 == 0) label(measurer, look.short(p.day), small, Offset(x(i), y), side)
        }
        label(measurer, look.lira(0), small, Offset(size.width, zero + 10.dp.toPx()), 1f)
    }
}

/** This stretch's running total against the range of the earlier ones, with the limit being tried. */
@Composable
internal fun CategoryChart(
    story: CategoryStory,
    start: LocalDate,
    next: LocalDate,
    limit: Long?,
    look: MoneyLook,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val length = ChronoUnit.DAYS.between(start, next).toInt().coerceAtLeast(2)
    val limitWord = stringResource(R.string.money_limit_word)
    Column(Modifier.fillMaxWidth().padding(top = Space.md)) {
        Canvas(Modifier.fillMaxWidth().height(192.dp).clearAndSetSemantics {}) {
            val floor = size.height - 26.dp.toPx()
            val pad = 6.dp.toPx()
            val all = story.running.map { it.toDouble() } + story.band.map { it.last.toDouble() } + (limit ?: 0).toDouble()
            val scale = MoneyScale(all, 20.dp.toPx(), floor)

            fun x(i: Int) = axis(i, length - 1, size.width - pad, pad)

            fun at(
                i: Int,
                v: Long,
            ) = Offset(x(i), scale.y(v.toDouble()))
            if (story.band.isNotEmpty()) {
                val high = story.band.mapIndexed { i, r -> at(i, r.last) }
                val low = story.band.mapIndexed { i, r -> at(i, r.first) }
                drawPath(areaPath(high, low), c.bgModule)
                // One earlier stretch is a line, not a range.
                drawPath(linePath(high), c.borderStrong, style = Stroke(1.dp.toPx()))
            }
            if (limit != null) {
                val y = scale.y(limit.toDouble())
                drawLine(c.warn, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), pathEffect = dash(4f, 4f))
                label(measurer, limitWord, small.copy(color = c.labelSecondary), Offset(0f, y - 11.dp.toPx()))
            }
            val points = story.running.mapIndexed(::at)
            drawPath(linePath(points), c.accentText, style = lineStroke())
            points.lastOrNull()?.let {
                drawCircle(c.bgBase, 8.dp.toPx(), it)
                drawCircle(c.labelPrimary, 5.5.dp.toPx(), it)
            }
            val y = size.height - 8.dp.toPx()
            label(measurer, look.short(start), small, Offset(0f, y))
            label(measurer, look.short(next.minusDays(1)), small, Offset(size.width, y), 1f)
        }
        MoneyKey(
            listOfNotNull(
                c.accentText to stringResource(R.string.money_key_now),
                (c.borderStrong to stringResource(R.string.money_usual_range)).takeIf { story.band.isNotEmpty() },
            ),
        )
    }
}

/** An average Monday, Tuesday…; the dear one is marked and named in the text above. */
@Composable
internal fun WeekdayBars(
    values: List<Long>,
    peak: DayOfWeek?,
    look: MoneyLook,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val most = values.maxOrNull()?.takeIf { it > 0 } ?: return
    val spoken = DayOfWeek.entries.joinToString { "${look.name(it)} ${look.lira(values[it.ordinal])}" }
    Canvas(Modifier.fillMaxWidth().height(128.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val slot = size.width / DayOfWeek.entries.size
        val w = slot * 0.62f
        val floor = size.height - 26.dp.toPx()
        values.forEachIndexed { i, v ->
            val h = (floor - 24.dp.toPx()) * v / most
            val x = slot * i + (slot - w) / 2
            if (h > 0) drawRoundRect(if (peak?.ordinal == i) c.warn else c.accent, Offset(x, floor - h), Size(w, h), CornerRadius(4.dp.toPx()))
            if (!look.hidden) {
                label(measurer, look.lira(v).substringBefore(MoneyLook.NBSP), small.copy(color = c.labelSecondary), Offset(x + w / 2, floor - h - 11.dp.toPx()), 0.5f)
            }
            label(measurer, look.shortName(DayOfWeek.entries[i]), small, Offset(x + w / 2, size.height - 9.dp.toPx()), 0.5f)
        }
    }
}

/** One payment on the month's line. */
internal class PaymentDot(
    val day: Int,
    val amount: Long,
    val name: String,
)

/** Payments on the days of the month they leave; the bigger the circle, the bigger the payment. */
@Composable
internal fun PaymentLine(
    items: List<PaymentDot>,
    today: Int,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val word = stringResource(R.string.money_today)
    val most = items.maxOfOrNull { it.amount }?.coerceAtLeast(1) ?: return
    val named = items.sortedByDescending { it.amount }.take(NAMED).sortedBy { it.day }
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(132.dp).clearAndSetSemantics {}) {
        val mid = 58.dp.toPx()
        val pad = 26.dp.toPx()

        fun x(day: Int) = axis(day - 1, LAST, size.width - pad, pad)

        fun r(v: Long) = (4 + 18 * sqrt(v.toFloat() / most)).dp.toPx()
        drawLine(c.borderStrong, Offset(0f, mid), Offset(size.width, mid), 2.dp.toPx(), StrokeCap.Round)
        items.sortedByDescending { it.amount }.forEach {
            drawCircle(c.bgBase, r(it.amount) + 2.dp.toPx(), Offset(x(it.day), mid))
            drawCircle(c.accent, r(it.amount), Offset(x(it.day), mid), alpha = if (it.day <= today) WAITING else 1f)
        }
        drawLine(c.labelPrimary, Offset(x(today), mid - 16.dp.toPx()), Offset(x(today), mid + 16.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        named.forEachIndexed { i, it ->
            val off = r(it.amount) + 13.dp.toPx()
            label(measurer, it.name, small.copy(color = c.labelSecondary), Offset(x(it.day), if (i % 2 == 0) mid - off else mid + off), 0.5f)
        }
        val y = size.height - 8.dp.toPx()
        label(measurer, "1", small, Offset(x(1), y), 0.5f)
        label(measurer, "31", small, Offset(x(LAST + 1), y), 0.5f)
        if (today in 5..27) label(measurer, word, small, Offset(x(today), y), 0.5f)
    }
}

private const val NAMED = 3
private const val LAST = 30
