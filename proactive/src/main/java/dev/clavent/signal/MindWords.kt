package dev.clavent.signal

import dev.clavent.budget.Money
import dev.clavent.proactive.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One side of a priority as "Neden?" shows it. */
data class Side(
    val label: String,
    val value: Double,
    val text: String,
)

/** Fixed sentences for findings and the way numbers are written; [res] resolves a string id with its arguments. */
class MindWords(
    private val locale: () -> Locale,
    private val res: (Int, List<Any>) -> String,
) {
    private fun s(
        id: Int,
        vararg args: Any,
    ) = res(id, args.toList())

    fun amount(
        v: Double,
        m: Measure?,
    ): String =
        when (m) {
            Measure.LIRA -> whole(v) + "\u00A0" + Money.sign
            Measure.USDT -> s(R.string.mind_usdt, (if (v > 0) "+" else "") + decimal(v, if (abs(v) < SMALL) 1 else 0))
            Measure.MINUTES -> {
                val t = v.roundToInt()
                if (t < HOUR) s(R.string.mind_minutes, t) else s(R.string.mind_hours_minutes, t / HOUR, t % HOUR)
            }
            Measure.HOURS -> s(R.string.mind_hours, decimal(v, 1))
            Measure.GLASSES -> s(R.string.mind_glasses, decimal(v, 1))
            Measure.COUNT, null -> if (abs(v) < SMALL && v != Math.rint(v)) decimal(v, 1) else whole(v)
        }

    private fun whole(v: Double): String = NumberFormat.getIntegerInstance(locale()).format(Math.round(v))

    private fun decimal(
        v: Double,
        digits: Int,
    ): String = NumberFormat.getNumberInstance(locale()).apply { maximumFractionDigits = digits }.format(v)

    fun percent(share: Double): String = s(R.string.mind_percent, (share * HUNDRED).roundToInt().coerceAtLeast(if (share > 0) 1 else 0))

    fun day(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern(if (locale().language == "tr") "d MMMM EEEE" else "EEEE, d MMMM", locale()))

    /** "24 Ara": a day on an axis. */
    fun shortDay(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("d MMM", locale()))

    private fun late(f: Finding) = f.after < f.before

    /** A round limit near the old level: per month, or per weekend when only weekends moved. */
    private fun limit(f: Finding): String {
        val raw = f.before * if (f.part == DayPart.WEEKEND) 2.0 else DAYS_IN_MONTH
        val step = if (raw >= THOUSAND) 100 else 50
        return amount(((raw / step).roundToInt().coerceAtLeast(1) * step).toDouble(), Measure.LIRA)
    }

    fun title(f: Finding): String =
        when (f.kind) {
            FindingKind.CHANGE ->
                when {
                    f.measure == Measure.LIRA && f.part == DayPart.WEEKEND -> s(R.string.mind_title_limit_weekend, f.name, limit(f))
                    f.measure == Measure.LIRA -> s(R.string.mind_title_limit, f.name, limit(f))
                    f.area == Area.FUTURES -> s(R.string.mind_title_futures)
                    late(f) -> s(R.string.mind_title_low, f.name)
                    else -> s(R.string.mind_title_high, f.name)
                }
            FindingKind.SHORTFALL -> s(R.string.mind_title_shortfall, percent(f.chance ?: 0.0))
            FindingKind.CLASH -> s(R.string.mind_title_clash, f.evidence.lastOrNull()?.let { day(it.day) }.orEmpty())
            FindingKind.THOUGHT -> f.name
        }

    fun why(f: Finding): String =
        when (f.kind) {
            FindingKind.CHANGE -> {
                val part =
                    when (f.part) {
                        DayPart.ALL -> R.string.mind_why_all
                        DayPart.WEEKEND -> R.string.mind_why_weekend
                        DayPart.WORKDAY -> R.string.mind_why_workday
                    }
                s(part, amount(f.after, f.measure), amount(f.before, f.measure)) +
                    f.monthly?.let { " " + s(R.string.mind_why_monthly, amount(it, f.measure)) }.orEmpty()
            }
            FindingKind.SHORTFALL -> s(R.string.mind_why_shortfall, amount(f.before, f.measure), amount(f.after, f.measure))
            FindingKind.CLASH -> s(R.string.mind_why_clash, titled(f, 0), titled(f, 1))
            FindingKind.THOUGHT -> ""
        }

    private fun titled(
        f: Finding,
        i: Int,
    ) = f.evidence.getOrNull(i)?.let { "${it.title} (${it.time})" }.orEmpty()

    /** What the agent is asked to do after the user's tap; the user reads it in the chat. */
    fun request(f: Finding): String =
        when (f.kind) {
            FindingKind.CHANGE ->
                when {
                    f.measure == Measure.LIRA && f.part == DayPart.WEEKEND -> s(R.string.mind_do_limit_weekend, f.name, limit(f))
                    f.measure == Measure.LIRA -> s(R.string.mind_do_limit, f.name, limit(f))
                    f.area == Area.FUTURES -> s(R.string.mind_do_futures)
                    else -> s(R.string.mind_do_plan, f.name, amount(f.before, f.measure), amount(f.after, f.measure))
                }
            FindingKind.SHORTFALL -> s(R.string.mind_do_shortfall)
            FindingKind.CLASH -> s(R.string.mind_do_clash, titled(f, 0), titled(f, 1))
            FindingKind.THOUGHT -> f.name
        }

    fun action(f: Finding): String =
        s(
            when {
                f.kind == FindingKind.CHANGE && f.measure == Measure.LIRA -> R.string.mind_action_limit
                f.kind == FindingKind.CHANGE && f.area == Area.FUTURES -> R.string.mind_action_review
                f.kind == FindingKind.CHANGE || f.kind == FindingKind.SHORTFALL -> R.string.mind_action_plan
                f.kind == FindingKind.CLASH -> R.string.mind_action_clash
                else -> R.string.mind_action_do
            },
        )

    fun sides(f: Finding): List<Side> {
        val change = if (f.before == 0.0) 0.0 else abs(f.after - f.before) / abs(f.before)
        val impact =
            when {
                f.monthly != null -> s(R.string.mind_side_monthly, amount(f.monthly, f.measure))
                f.kind == FindingKind.CHANGE -> s(R.string.mind_side_change, percent(change))
                f.kind == FindingKind.SHORTFALL -> s(R.string.mind_side_shortfall, percent(f.chance ?: 0.0))
                f.kind == FindingKind.CLASH -> s(R.string.mind_side_clash)
                else -> s(R.string.mind_side_thought, f.evidence.size)
            }
        val sure =
            when {
                f.kind == FindingKind.CHANGE -> s(R.string.mind_side_chance, f.days, percent(f.chance ?: 0.0))
                f.kind == FindingKind.SHORTFALL -> s(R.string.mind_side_days, f.days)
                f.kind == FindingKind.CLASH -> s(R.string.mind_side_written)
                else -> s(R.string.mind_side_model)
            }
        val due =
            when (val d = f.dueIn) {
                null -> s(R.string.mind_side_no_date)
                0 -> s(R.string.mind_side_today)
                else -> s(R.string.mind_side_days_left, d)
            }
        val use = if (f.answered == 0) s(R.string.mind_side_no_answers) else s(R.string.mind_side_answers, f.answered, f.used)
        return listOf(
            Side(s(R.string.mind_side_impact), f.priority.impact, impact),
            Side(s(R.string.mind_side_sure), f.priority.confidence, sure),
            Side(s(R.string.mind_side_time), f.priority.timing, due),
            Side(s(R.string.mind_side_use), f.priority.usefulness, use),
        )
    }

    /** The one sentence over the link's two rows of dots. */
    fun link(l: LinkView): String {
        val gap = amount(abs(l.gap), l.measure).removePrefix("+")
        val more = l.gap > 0
        val id =
            when {
                l.lagDays == 0 && more -> R.string.mind_link_same_more
                l.lagDays == 0 -> R.string.mind_link_same_less
                more -> R.string.mind_link_next_more
                else -> R.string.mind_link_next_less
            }
        return s(id, l.cause, l.effect.lowercase(locale()), gap, l.low.size + l.high.size)
    }

    private companion object {
        const val HOUR = 60
        const val HUNDRED = 100
        const val SMALL = 100.0
        const val THOUSAND = 1_000.0
        const val DAYS_IN_MONTH = 30.4
    }
}
