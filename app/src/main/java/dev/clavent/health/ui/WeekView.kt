package dev.clavent.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.CuffWeek
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.Reading
import dev.clavent.health.WeekPlan
import dev.clavent.health.WeekSlot
import dev.clavent.health.WeekState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** What the measuring week's buttons do. */
internal class WeekActions(
    val start: () -> Unit = {},
    val stop: () -> Unit = {},
    val undo: () -> Unit = {},
    val keep: () -> Unit = {},
    val doctor: () -> Unit = {},
)

/** The measuring week on the blood pressure page: before the first one, while one runs, and after it. */
@Composable
internal fun WeekSection(
    s: WeekState,
    evening: Boolean,
    act: WeekActions,
) {
    val week = s.week
    when {
        week == null ->
            MoneySection(stringResource(R.string.health_week_enough_title)) {
                MoneyText(stringResource(R.string.health_week_enough))
                CpButton(stringResource(R.string.health_week_begin), act.start, Modifier.padding(top = Space.md))
            }
        s.running ->
            MoneySection(stringResource(R.string.health_week_day, s.day)) {
                MoneyText(todo(s, week, evening))
                WeekDots(week, s.today)
                MoneyNote(stringResource(R.string.health_week_first_note))
                MoneyGo(stringResource(R.string.health_week_stop), Modifier, Cp.colors.labelSecondary, act.stop)
            }
        s.planned ->
            MoneySection(stringResource(R.string.health_week_title)) {
                MoneyLine(
                    stringResource(R.string.health_week_planned, day(week.start)),
                    rhythm(s.memory.plan),
                    action = stringResource(R.string.health_week_stop),
                    onAction = act.stop,
                    last = true,
                )
            }
        else -> Over(s, week, act)
    }
    if (s.memory.before != null) Changed(s.memory.plan, act)
}

/** The next thing to do, in one sentence. */
@Composable
private fun todo(
    s: WeekState,
    week: CuffWeek,
    evening: Boolean,
): String {
    val slot = week.slot(s.today, evening)
    return when {
        slot.readings == 1 -> stringResource(R.string.health_week_once_more)
        !slot.done -> stringResource(if (evening) R.string.health_week_now_evening else R.string.health_week_now_morning)
        !evening -> stringResource(R.string.health_week_morning_done, s.memory.plan.evening.toString())
        s.day == CuffWeek.DAYS.toInt() -> stringResource(R.string.health_week_all_done)
        else -> stringResource(R.string.health_week_evening_done, s.memory.plan.morning.toString())
    }
}

@Composable
private fun Over(
    s: WeekState,
    week: CuffWeek,
    act: WeekActions,
) {
    MoneySection(stringResource(R.string.health_week_last, day(week.start), day(week.end))) {
        if (week.enough) {
            Averages(week.average(false), week.average(true))
            WeekDots(week, s.today)
            MoneyNote(stringResource(R.string.health_week_first_note))
        } else {
            MoneyText(pluralStringResource(R.plurals.health_week_too_few, week.days, week.days, CuffWeek.LEAST_DAYS))
            WeekDots(week, s.today)
        }
        if (week.enough) {
            MoneyLine(
                stringResource(R.string.health_doctor_page),
                stringResource(R.string.health_week_on_page),
                action = stringResource(R.string.health_open),
                onAction = act.doctor,
            )
        }
        val next = s.next
        MoneyLine(
            if (next == null) {
                stringResource(R.string.health_week_no_next)
            } else {
                stringResource(R.string.health_week_next, day(maxOf(next, s.today)))
            },
            rhythm(s.memory.plan),
            action = stringResource(R.string.health_week_start),
            onAction = act.start,
            last = true,
        )
    }
}

/** Both halves of the day side by side; one of them may be missing. */
@Composable
private fun Averages(
    morning: Reading?,
    evening: Reading?,
) {
    val text = { r: Reading -> HealthFormat.value(HealthMetric.BLOOD_PRESSURE, r) }
    MoneyText(
        when {
            morning != null && evening != null -> stringResource(R.string.health_week_both, text(morning), text(evening))
            morning != null -> stringResource(R.string.health_week_only_morning, text(morning))
            else -> stringResource(R.string.health_week_only_evening, evening?.let(text).orEmpty())
        },
    )
}

/** The agent may change the plan; what it changed stands here until the user has seen it. */
@Composable
private fun Changed(
    plan: WeekPlan,
    act: WeekActions,
) {
    MoneySection(stringResource(R.string.health_week_changed)) {
        MoneyText(rhythm(plan))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
            MoneyGo(stringResource(R.string.health_week_keep), Modifier, onClick = act.keep)
            MoneyGo(stringResource(R.string.health_week_undo), Modifier, Cp.colors.labelSecondary, act.undo)
        }
    }
}

@Composable
private fun day(d: LocalDate): String = DateTimeFormatter.ofPattern("d MMMM", LocalConfiguration.current.locales[0]).format(d)

/** "30 günde bir, saat 08:00 ve 21:00". */
@Composable
private fun rhythm(p: WeekPlan): String {
    val weekday = p.weekday ?: return pluralStringResource(R.plurals.health_week_rhythm, p.everyDays, p.everyDays, p.morning.toString(), p.evening.toString())
    val locale = LocalConfiguration.current.locales[0]
    val name = weekday.getDisplayName(TextStyle.FULL_STANDALONE, locale).let { if (locale.language == "tr") it.lowercase(locale) else it }
    return pluralStringResource(R.plurals.health_week_rhythm_day, p.everyDays, p.everyDays, name, p.morning.toString(), p.evening.toString())
}

/** Seven days in two rows: full = measured twice, half = once, dash = missed, dotted = still to come. */
@Composable
private fun WeekDots(
    week: CuffWeek,
    today: LocalDate,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val rows = listOf(R.string.health_week_morning, R.string.health_week_evening).map { measurer.measure(stringResource(it), small.copy(color = c.labelSecondary)) }
    val days =
        (0 until CuffWeek.DAYS).map {
            val d = week.start.plusDays(it)
            val name = d.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale)
            measurer.measure(name, small.copy(color = if (d == today) c.labelPrimary else c.labelTertiary))
        }
    val desc = stringResource(R.string.health_week_desc, week.slots.count { it.done }, week.slots.size)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(108.dp).semantics { contentDescription = desc }) {
        val left = rows.maxOf { it.size.width } + 16.dp.toPx()
        val step = (size.width - left) / CuffWeek.DAYS
        val head = days.maxOf { it.size.height } + 8.dp.toPx()
        val line = (size.height - head) / 2
        for (i in 0 until CuffWeek.DAYS.toInt()) {
            val x = left + step * (i + 0.5f)
            drawText(days[i], topLeft = Offset(x - days[i].size.width / 2, 0f))
            for (k in 0..1) slot(week.slot(week.start.plusDays(i.toLong()), k == 1), today, Offset(x, head + line * (k + 0.5f)), c)
        }
        rows.forEachIndexed { k, t -> drawText(t, topLeft = Offset(0f, head + line * (k + 0.5f) - t.size.height / 2)) }
    }
}

private fun DrawScope.slot(
    s: WeekSlot,
    today: LocalDate,
    at: Offset,
    c: CpColors,
) {
    val r = 8.dp.toPx()
    val pen = 1.8.dp.toPx()
    when {
        s.done -> drawCircle(c.accent, r, at)
        s.readings > 0 -> {
            drawCircle(c.accent, r - pen / 2, at, style = Stroke(pen))
            drawCircle(c.accent, r / 2, at)
        }
        s.date < today -> drawLine(c.warn, Offset(at.x - r / 1.6f, at.y), Offset(at.x + r / 1.6f, at.y), 2.4.dp.toPx(), StrokeCap.Round)
        s.date == today -> drawCircle(c.labelPrimary, r - pen / 2, at, style = Stroke(pen))
        else -> {
            val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
            drawCircle(c.labelTertiary, r - pen / 2, at, style = Stroke(1.4.dp.toPx(), pathEffect = dash))
        }
    }
}
