package dev.clavent.tools.calendar

import dev.clavent.tools.comms.EventDraft
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What already stands where a new event would go. */
sealed interface CalendarClash {
    /** The very same event is there: a second try must not write it again. */
    data class Same(val event: CalEvent) : CalendarClash

    /** Other events take that time; only the times are kept, never what they are. */
    data class Busy(val slots: List<LongRange>) : CalendarClash

    data object Free : CalendarClash

    companion object {
        private val AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        fun of(
            draft: EventDraft,
            events: List<CalEvent>,
        ): CalendarClash {
            events.firstOrNull { it.allDay == draft.allDay && it.begin == draft.startMs && it.title.trim().equals(draft.title, ignoreCase = true) }?.let { return Same(it) }
            // A whole-day entry (a birthday, a holiday) takes nobody's hour.
            if (draft.allDay) return Free
            val busy = busy(events, draft.startMs, draft.endMs)
            return if (busy.isEmpty()) Free else Busy(busy)
        }

        /** The taken times between [from] and [to], joined where they touch and cut at the edges. */
        fun busy(
            events: List<CalEvent>,
            from: Long,
            to: Long,
        ): List<LongRange> {
            val out = mutableListOf<LongRange>()
            events.filter { !it.allDay && !it.open && it.end > from && it.begin < to && it.end > it.begin }.sortedBy { it.begin }.forEach { e ->
                val begin = maxOf(e.begin, from)
                val end = minOf(e.end, to)
                val last = out.lastOrNull()
                if (last != null && begin <= last.last) out[out.lastIndex] = last.first..maxOf(last.last, end) else out += begin..end
            }
            return out
        }

        fun words(
            slots: List<LongRange>,
            zone: ZoneId,
        ): String =
            slots.joinToString("; ") { s ->
                val begin = Instant.ofEpochMilli(s.first).atZone(zone)
                val end = Instant.ofEpochMilli(s.last).atZone(zone)
                "${AT.format(begin)} - ${if (begin.toLocalDate() == end.toLocalDate()) TIME.format(end) else AT.format(end)}"
            }
    }
}

/** A day, or a day with an hour; [late] takes the end of the day when no hour is given. */
internal fun calendarMoment(
    text: String,
    late: Boolean,
    zone: ZoneId,
): Long? =
    runCatching {
        val t = text.trim()
        if (t.length <= DAY_CHARS) {
            LocalDate.parse(t).plusDays(if (late) 1 else 0).atStartOfDay(zone).toInstant().toEpochMilli()
        } else {
            java.time.LocalDateTime.parse(t, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")).atZone(zone).toInstant().toEpochMilli()
        }
    }.getOrNull()

private const val DAY_CHARS = 10
