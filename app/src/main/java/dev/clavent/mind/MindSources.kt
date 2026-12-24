package dev.clavent.mind

import dev.clavent.budget.Due
import dev.clavent.budget.Dues
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.futures.Position
import dev.clavent.futures.TradingDay
import dev.clavent.health.HealthDay
import dev.clavent.health.Measurement
import dev.clavent.signal.DaySeries
import dev.clavent.signal.EventRecord
import dev.clavent.signal.Evidence
import dev.clavent.signal.Payment
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.tools.notify.NotificationEntry
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Records of each area turned into one number a day (ADR-0100); no Android and no text in here. */
internal object MindSources {
    const val DAYS = 56L
    const val SPEND = "spend"
    private const val CATEGORIES = 5
    private const val CATEGORY_DAYS = 8
    private const val RECORDS = 40
    private const val KURUS = 100.0
    private const val MINUTES_IN_HOUR = 60.0

    /** Daily variable spending; the card bill is a payment, not a day's habit. A day without a record is a day without spending once records have begun. */
    fun spending(
        entries: List<Entry>,
        today: LocalDate,
        key: String = SPEND,
        since: LocalDate? = null,
    ): DaySeries {
        val own = entries.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) && it.date in today.minusDays(DAYS)..today }
        val first = since ?: own.minOfOrNull { it.date } ?: return DaySeries(key, emptyMap(), adds = true)
        val sums = own.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.amount } / KURUS }
        return DaySeries(key, span(first, today).associateWith { sums[it] ?: 0.0 }, adds = true)
    }

    /** The categories spent in often enough to have a normal, most frequent first: name → series. */
    fun categories(
        entries: List<Entry>,
        today: LocalDate,
    ): List<Pair<String, DaySeries>> {
        val own = entries.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) && it.date in today.minusDays(DAYS)..today && it.category.isNotBlank() }
        val first = own.minOfOrNull { it.date } ?: return emptyList()
        return own.groupBy { it.category.trim() }.filterValues { l -> l.map { it.date }.distinct().size >= CATEGORY_DAYS }
            .entries.sortedByDescending { (_, l) -> l.map { it.date }.distinct().size }.take(CATEGORIES)
            .map { (name, l) -> name to spending(l, today, "$SPEND:$name", first) }
    }

    fun spendRecords(
        entries: List<Entry>,
        category: String?,
    ): List<Evidence> =
        entries.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) && (category == null || it.category.trim() == category) }
            .sortedByDescending { it.date }.take(RECORDS)
            .map { Evidence(it.note.ifBlank { it.category }, it.date, it.amount / KURUS) }

    /** What still leaves before the next payday, the expected card bill among it. */
    fun payments(dues: List<Due>): List<Payment> = dues.map { Payment(it.day, it.label, it.amount / KURUS) }.sortedBy { it.day }

    /** Closed virtual trades of the current portfolio, summed by the trading day; days without a close are left out. */
    fun paper(
        positions: List<Position>,
        contextId: String,
        portfolio: Long,
        today: LocalDate,
    ): DaySeries {
        val closed =
            positions.filter { it.contextId == contextId && it.portfolio == portfolio && !it.unfilled && it.closedAt != null && it.pnl?.isFinite() == true }
        val days = closed.groupBy { TradingDay.dayOf(it.closedAt ?: 0) }.filterKeys { it in today.minusDays(DAYS)..today }
        return DaySeries("paper", days.mapValues { (_, l) -> l.sumOf { it.pnl ?: 0.0 } })
    }

    /** A health metric's number of each day ([HealthDay]); [scale] turns them into the shown unit. */
    fun totals(
        key: String,
        rows: List<Measurement>,
        zone: ZoneId,
        scale: Double = 1.0,
        adds: Boolean = true,
    ): DaySeries =
        DaySeries(
            key,
            HealthDay.byDay(rows, zone).mapValues { (_, v) -> v * scale },
            adds,
        )

    /** Hours of timed events a day; an empty day in the calendar is a zero. */
    fun meetings(
        events: List<CalEvent>,
        today: LocalDate,
        zone: ZoneId,
    ): DaySeries {
        val hours =
            events.filter { !it.allDay && it.end > it.begin }.groupBy { Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate() }
                .mapValues { (_, l) -> l.sumOf { Duration.ofMillis(it.end - it.begin).toMinutes() / MINUTES_IN_HOUR } }
        val first = hours.keys.filter { it <= today }.minOrNull() ?: return DaySeries("meetings", emptyMap())
        return DaySeries("meetings", span(first, today).associateWith { hours[it] ?: 0.0 })
    }

    fun records(
        events: List<CalEvent>,
        zone: ZoneId,
    ): List<EventRecord> =
        events.map { e ->
            val at = if (e.allDay) ZoneOffset.UTC else zone
            EventRecord(
                "event:${e.eventId ?: e.title.hashCode()}:${e.begin / 60_000}",
                e.title.ifBlank { "?" },
                Instant.ofEpochMilli(e.begin).atZone(at).toLocalDateTime(),
                Instant.ofEpochMilli(e.end).atZone(at).toLocalDateTime(),
                e.allDay,
            )
        }.distinctBy { it.id }

    /** Chat messages received a day: how many, never what. */
    fun messages(
        entries: List<NotificationEntry>,
        chats: Set<String>,
        today: LocalDate,
        zone: ZoneId,
    ): DaySeries {
        val own = entries.filter { it.packageName in chats }.groupBy { Instant.ofEpochMilli(it.postTime).atZone(zone).toLocalDate() }
        val first = own.keys.minOrNull() ?: return DaySeries("messages", emptyMap(), adds = true)
        return DaySeries("messages", span(first, today).associateWith { own[it]?.size?.toDouble() ?: 0.0 }, adds = true)
    }

    private fun span(
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate> = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
}
