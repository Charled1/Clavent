package dev.clavent.signal

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs

/** One look at everything, without a model: the ruler, the outlook, the findings and the one worth saying (ADR-0100). */
object MindScan {
    private const val RULER_ROWS = 10
    private const val SHOWN_DAYS = 28L
    private const val EVIDENCE = 12
    private const val AGENDA = 30
    private const val DAYS_IN_MONTH = 30.4
    private const val WEEKENDS_SHARE = 2.0 / 7

    /** A tenth of the month's usual spending is worth half the full impact. */
    private const val MONEY_SCALE = 0.1

    /** A third more or less of anything else is. */
    private const val CHANGE_SCALE = 0.35
    private const val SHORTFALL_FROM = 0.15
    private const val SHORTFALL_SCALE = 0.25
    private const val DAYS_HALF = 5.0
    private const val CLASH_IMPACT = 0.7
    private const val CLASH_SURE = 0.95
    private const val WEEK = 7L
    private const val MIN_FORECAST_WEEK = 5
    private const val MIN_MONTH_AHEAD = 7L

    fun run(
        inputs: MindInputs,
        track: Track,
        answers: List<Answer>,
        at: Long,
        /** The model's own thoughts from earlier looks; they stay until answered or their day has passed. */
        thoughts: List<Finding> = emptyList(),
        /** What the model chose last; it keeps its place while it still stands. */
        chosen: String? = null,
    ): MindView {
        val today = inputs.today
        val found =
            (
                changes(inputs, track, answers) + listOfNotNull(shortfall(inputs, track, answers)) + clashes(inputs, answers) +
                    thoughts.filter { t -> t.evidence.maxOfOrNull { it.day }?.isBefore(today) == false }
            ).sortedByDescending { it.value }
        val settled = answers.filter { it.day >= today.minusDays(Answer.QUIET_DAYS) }.map { it.id }.toSet()
        val top = Ranking.pick(found.map { Ranked(it.id, it.area.setting, it.priority, it.trust) }, settled)
        val kept = chosen?.takeIf { c -> c !in settled && found.any { it.id == c } }
        val agenda =
            inputs.events.sortedBy { it.start }.take(AGENDA).map { e ->
                AgendaItem(e.id, e.title, e.start.toLocalDate(), if (e.allDay) null else "${clock(e.start)}–${clock(e.end)}")
            }
        return MindView(today, at, ruler(inputs), outlook(inputs), link(inputs), found, kept ?: top?.key, agenda)
    }

    private fun ruler(inputs: MindInputs): List<RulerRow> =
        inputs.watched.map { w ->
            val d = Deviations.of(w.series, inputs.today)
            val row =
                RulerRow(
                    w.series.key,
                    w.area,
                    w.name,
                    w.measure,
                    w.series.values[inputs.today],
                    d?.position,
                    d?.outside == true,
                    w.series.before(inputs.today).size,
                )
            w to row
        }.filter { (w, row) -> !w.part || row.outside }.map { it.second }
            .sortedWith(compareByDescending<RulerRow> { it.outside }.thenByDescending { it.position?.let(::abs) ?: -1.0 })
            .take(RULER_ROWS)

    private fun forecast(
        b: BalanceNow,
        today: LocalDate,
    ): BalanceForecast? = Forecast.balance(b.now, b.spend, b.payments.map { it.day to it.amount }, today, b.until)

    private fun outlook(inputs: MindInputs): Outlook? {
        val b = inputs.balance ?: return null
        val f = forecast(b, inputs.today) ?: return null
        return Outlook(b.now, f.days.map { OutlookDay(it.date, it.low, it.mid, it.high) }, b.payments, f.belowZero)
    }

    private fun link(inputs: MindInputs): LinkView? {
        val whole = inputs.watched.filter { !it.part }.associateBy { it.series.key }
        // Two health records are told apart from the rest: the health area looks at them itself and twice (ADR-0113).
        val healthy = { key: String -> whole.getValue(key).area == Area.HEALTH }
        val l = Signals.links(whole.values.map { it.series }, inputs.today).firstOrNull { !healthy(it.cause) || !healthy(it.effect) } ?: return null
        val cause = whole.getValue(l.cause)
        val effect = whole.getValue(l.effect)
        return LinkView(cause.name, cause.area, effect.name, effect.area, effect.measure, l.lagDays, l.low, l.high)
    }

    private fun changes(
        inputs: MindInputs,
        track: Track,
        answers: List<Answer>,
    ): List<Finding> {
        val byKey = inputs.watched.associateBy { it.series.key }
        val shifts = Signals.shifts(inputs.watched.map { it.series }, inputs.today)
        // A category that explains the total says more than the total does.
        val parts = shifts.filter { byKey.getValue(it.key).part }.map { byKey.getValue(it.key).area }.toSet()
        return shifts.filter { s ->
            val w = byKey.getValue(s.key)
            val worse = if (s.after > s.before) w.better == Better.LESS else w.better == Better.MORE
            worse && w.area != Area.HEALTH && (w.part || w.area !in parts || w.area != Area.BUDGET)
        }.map { change(it, byKey.getValue(it.key), inputs, track, answers) }
    }

    private fun change(
        s: Shift,
        w: Watched,
        inputs: MindInputs,
        track: Track,
        answers: List<Answer>,
    ): Finding {
        val share =
            when (s.part) {
                DayPart.ALL -> 1.0
                DayPart.WEEKEND -> WEEKENDS_SHARE
                DayPart.WORKDAY -> 1 - WEEKENDS_SHARE
            }
        val monthly = abs(s.after - s.before) * DAYS_IN_MONTH * share
        val spend = inputs.balance?.spend?.before(inputs.today)?.map { it.second }?.takeIf { it.isNotEmpty() }?.average()
        val impact =
            if (w.measure == Measure.LIRA && spend != null) {
                Priority.impact(monthly, spend * DAYS_IN_MONTH * MONEY_SCALE)
            } else {
                Priority.impact(abs(s.after - s.before) / maxOf(abs(s.before), 1e-6), CHANGE_SCALE)
            }
        val due = if (s.part == DayPart.WEEKEND) untilWeekend(inputs.today) else null
        val recent = w.series.before(inputs.today).filter { it.first >= inputs.today.minusDays(SHOWN_DAYS) }
        val normal = w.series.before(s.days.min()).map { it.second }
        val records = inputs.records[s.key].orEmpty().filter { it.day in s.days }.sortedByDescending { it.value }
        val fallback = recent.filter { it.first in s.days }.map { Evidence("", it.first, it.second) }.sortedByDescending { it.day }
        val feedback = Answer.feedback(answers, w.area, inputs.today)
        return Finding(
            id = "change:${s.key}:${s.part}",
            area = w.area,
            kind = FindingKind.CHANGE,
            name = w.name,
            priority =
                Priority(impact, Priority.confidence(s.p, s.n), Priority.timing(due), Priority.usefulness(feedback)),
            measure = w.measure,
            part = s.part,
            before = s.before,
            after = s.after,
            chance = s.p,
            days = s.n,
            dueIn = due,
            monthly = if (w.measure == Measure.LIRA) monthly else null,
            trust = track.trust(w.area.setting),
            used = feedback.used,
            answered = feedback.used + feedback.passed,
            values = recent.map { DayValue(it.first, it.second) },
            normalLow = normal.takeIf { it.isNotEmpty() }?.let { Stats.quantile(it, 0.1) },
            normalHigh = normal.takeIf { it.isNotEmpty() }?.let { Stats.quantile(it, 0.9) },
            evidence = records.ifEmpty { fallback }.take(EVIDENCE),
        )
    }

    private fun untilWeekend(today: LocalDate): Int =
        if (Days.weekend(today)) {
            0
        } else {
            ChronoUnit.DAYS.between(today, today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))).toInt()
        }

    private fun shortfall(
        inputs: MindInputs,
        track: Track,
        answers: List<Answer>,
    ): Finding? {
        val b = inputs.balance ?: return null
        val f = forecast(b, inputs.today)?.takeIf { it.belowZero >= SHORTFALL_FROM } ?: return null
        val first = f.days.firstOrNull { it.low < 0 } ?: f.last
        val due = ChronoUnit.DAYS.between(inputs.today, first.date).toInt()
        val days = b.spend.before(inputs.today).size
        val feedback = Answer.feedback(answers, Area.BUDGET, inputs.today)
        return Finding(
            id = "shortfall:${b.until}",
            area = Area.BUDGET,
            kind = FindingKind.SHORTFALL,
            name = "",
            priority =
                Priority(
                    Priority.impact(f.belowZero, SHORTFALL_SCALE),
                    days / (days + DAYS_HALF),
                    Priority.timing(due),
                    Priority.usefulness(feedback),
                ),
            measure = Measure.LIRA,
            before = f.last.low,
            after = f.last.high,
            chance = f.belowZero,
            days = days,
            dueIn = due,
            trust = track.trust(Area.BUDGET.setting),
            used = feedback.used,
            answered = feedback.used + feedback.passed,
            evidence = b.payments.sortedBy { it.day }.map { Evidence(it.label, it.day, it.amount) }.take(EVIDENCE),
        )
    }

    private fun clashes(
        inputs: MindInputs,
        answers: List<Answer>,
    ): List<Finding> {
        val timed = inputs.events.filter { !it.allDay && it.end > it.start }.sortedBy { it.start }
        val feedback = Answer.feedback(answers, Area.CALENDAR, inputs.today)
        // A long event may run into one that is not its neighbour in the list.
        val pairs = timed.flatMapIndexed { i, a -> timed.drop(i + 1).takeWhile { it.start < a.end }.filter { it.title != a.title }.map { a to it } }
        return pairs.filter { (a, b) -> inputs.now == null || minOf(a.end, b.end) > inputs.now }.map { (a, b) ->
            val due = ChronoUnit.DAYS.between(inputs.today, b.start.toLocalDate()).toInt()
            Finding(
                id = "clash:${a.id}:${b.id}:${b.start.toEpochSecond(ZoneOffset.UTC)}",
                area = Area.CALENDAR,
                kind = FindingKind.CLASH,
                name = a.title,
                priority = Priority(CLASH_IMPACT, CLASH_SURE, Priority.timing(due), Priority.usefulness(feedback)),
                dueIn = due,
                used = feedback.used,
                answered = feedback.used + feedback.passed,
                evidence = listOf(a, b).map { Evidence(it.title, it.start.toLocalDate(), time = "${clock(it.start)}–${clock(it.end)}") },
            )
        }
    }

    internal fun clock(t: LocalDateTime): String = "%02d:%02d".format(java.util.Locale.ROOT, t.hour, t.minute)

    /** New ranges said out loud, and the finished ones judged. One open week per series; one month end per month. */
    fun predict(
        inputs: MindInputs,
        track: Track,
    ): Track {
        val today = inputs.today
        val byKey = inputs.watched.associateBy { it.series.key }
        var out =
            track.settle(today) { p ->
                val key = p.key.removePrefix(WEEK_KEY).substringBeforeLast(':')
                if (p.key.startsWith(WEEK_KEY)) {
                    byKey[key]?.series?.values?.filterKeys { it > p.made && it <= p.due }?.values
                        ?.takeIf { it.size >= MIN_FORECAST_WEEK }?.average()
                } else {
                    inputs.closing(p.due)
                }
            }
        for (w in inputs.watched.filter { !it.part }) {
            val open = out.all.any { it.key.startsWith("$WEEK_KEY${w.series.key}:") && !it.due.isBefore(today) }
            val range = if (open) null else Forecast.week(w.series, today)
            if (range != null) {
                val due = today.plusDays(WEEK)
                out = out.add(Prediction("$WEEK_KEY${w.series.key}:$due", w.area.setting, range.first, range.second, due, today))
            }
        }
        val b = inputs.balance
        if (b != null && ChronoUnit.DAYS.between(today, b.until) >= MIN_MONTH_AHEAD) {
            forecast(b, today)?.let {
                out = out.add(Prediction("month:${b.until}", Area.BUDGET.setting, it.last.low, it.last.high, b.until, today))
            }
        }
        return out
    }

    private const val WEEK_KEY = "week:"
}
