package dev.clavent.ui.home

import dev.clavent.automation.AgentTask
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.ui.chat.HomeCards
import dev.clavent.ui.chat.ThreadEvent
import dev.clavent.ui.chat.ThreadPhase
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the calendar says about the rest of the day: the home page's headline (maketler-8). */
internal sealed interface DayState {
    data class Busy(val until: LocalTime, val title: String) : DayState

    data class FreeUntil(val at: LocalTime, val title: String) : DayState

    data class Reminder(val at: LocalTime, val text: String) : DayState

    /** There were appointments, all of them are over. */
    data object Over : DayState

    data object Empty : DayState

    /** The calendar may not be read; nothing is claimed about it. */
    data object Unknown : DayState
}

/** A mark on the user's lane, in hours of the day; a reminder is a moment and has no [to]. */
internal data class DayMark(
    val from: Float,
    val to: Float?,
    val title: String,
)

internal data class WorkMark(
    val hour: Float,
    val phase: ThreadPhase,
    val name: String,
)

/** What the agent did today and does next. */
internal data class DayWork(
    val done: Int = 0,
    val stuck: Int = 0,
    val running: String? = null,
    val next: Pair<LocalTime, String>? = null,
    val marks: List<WorkMark> = emptyList(),
)

/**
 * What the one filled panel may ask, the most binding first: the order here is the order on the page. A waiting
 * approval is not among them: its card already stands above the text field on every chat page.
 */
internal enum class AskKind(val question: Boolean) {
    WAITING(true),
    GOAL(true),
    HABIT(true),
    OVERLAP(false),
    SUGGESTION(false),
    HINT(false),
}

internal data class HomeAsk(
    val id: String,
    val kind: AskKind,
    val title: String,
    val note: String?,
    val yes: String,
    val no: String? = null,
    /** "Never again", where the source supports it. */
    val never: String? = null,
)

private const val HOURS = 24
private const val MINUTES = 60f
private const val AXIS_START = 6
private const val AREAS = 6
private const val TEN = 10

private fun hours(t: LocalTime): Float = t.hour + t.minute / MINUTES

private fun hourOf(
    millis: Long,
    day: LocalDate,
    zone: ZoneId,
): Float {
    val at = Instant.ofEpochMilli(millis).atZone(zone)
    return when {
        at.toLocalDate() < day -> 0f
        at.toLocalDate() > day -> HOURS.toFloat()
        else -> hours(at.toLocalTime())
    }
}

private fun reminders(
    tasks: List<AgentTask>,
    day: LocalDate,
): List<Pair<LocalTime, String>> =
    tasks.filter { it.enabled && it.remindOnly }
        .mapNotNull { t -> taskFireTime(t, day)?.let { it to t.prompt.trim().ifBlank { t.name } } }
        .sortedBy { it.first }

internal fun dayState(
    events: List<CalEvent>?,
    tasks: List<AgentTask>,
    now: ZonedDateTime,
): DayState {
    if (events == null) return DayState.Unknown
    val timed = events.filter { !it.allDay }
    val at = now.toInstant().toEpochMilli()

    fun clock(millis: Long) = Instant.ofEpochMilli(millis).atZone(now.zone).toLocalTime()
    timed.filter { it.begin <= at && at < it.end }.maxByOrNull { it.end }?.let { return DayState.Busy(clock(it.end), it.title) }
    timed.filter { it.begin > at }.minByOrNull { it.begin }?.let { return DayState.FreeUntil(clock(it.begin), it.title) }
    reminders(tasks, now.toLocalDate()).firstOrNull { it.first > now.toLocalTime() }?.let { return DayState.Reminder(it.first, it.second) }
    return if (timed.isEmpty()) DayState.Empty else DayState.Over
}

internal fun dayLane(
    events: List<CalEvent>?,
    tasks: List<AgentTask>,
    now: ZonedDateTime,
): List<DayMark> {
    val day = now.toLocalDate()
    val booked = events.orEmpty().filter { !it.allDay }.map { DayMark(hourOf(it.begin, day, now.zone), hourOf(it.end, day, now.zone), it.title) }
    return (booked + reminders(tasks, day).map { DayMark(hours(it.first), null, it.second) }).sortedBy { it.from }
}

internal fun dayWork(
    timeline: List<ThreadEvent>,
    zone: ZoneId,
): DayWork {
    fun clock(e: ThreadEvent) = Instant.ofEpochMilli(e.time).atZone(zone).toLocalTime()
    return DayWork(
        done = timeline.count { it.phase == ThreadPhase.DONE },
        stuck = timeline.count { it.phase == ThreadPhase.ATTENTION },
        running = timeline.firstOrNull { it.phase == ThreadPhase.RUNNING }?.name,
        next = timeline.filter { it.phase == ThreadPhase.PLANNED }.minByOrNull { it.time }?.let { clock(it) to it.name },
        marks = timeline.sortedBy { it.time }.map { WorkMark(hours(clock(it)), it.phase, it.name) },
    )
}

/** The first hour drawn: six, or the hour of whatever came before it. */
internal fun axisStart(
    marks: List<Float>,
    now: Float,
): Int = minOf(AXIS_START, (marks + now).min().toInt())

/** Where a lane's name begins: at the edge, or right of the present hour when its line would strike the name through. */
internal fun laneNameAt(
    now: Float,
    edge: Float,
    width: Float,
    gap: Float,
): Float = if (now < edge + width + gap) now + gap else edge

/**
 * Where each name goes under its mark ([wanted]: x and width, left to right). A name that would leave the line is
 * moved back in; one that would touch the name before it is left out. The spoken description still has all of them.
 */
internal fun laneLabels(
    wanted: List<Pair<Float, Float>>,
    width: Float,
    gap: Float,
): List<Float?> {
    var free = 0f
    return wanted.map { (x, w) ->
        val at = minOf(x, width - w).coerceAtLeast(0f)
        if (at < free) {
            null
        } else {
            free = at + w + gap
            at
        }
    }
}

internal fun firstAsk(asks: List<HomeAsk>): HomeAsk? = asks.minByOrNull { it.kind.ordinal }

internal fun questionCount(asks: List<HomeAsk>): Int = asks.count { it.kind.question }

/** The areas on the page: the first six the user switched on, the rest is under "Bütün alanlar". */
internal fun homeAreas(on: Set<String>): List<String> = HomeCards.visible(on).take(AREAS)

/** The number a clock is read with last: 09:15 ends in "on beş", 13:00 in "on üç". */
private fun lastSpoken(t: LocalTime): Int {
    val n = if (t.minute != 0) t.minute else t.hour
    return if (n % TEN != 0) n % TEN else n
}

private val TO = mapOf(0 to "a", 1 to "e", 2 to "ye", 3 to "e", 4 to "e", 5 to "e", 6 to "ya", 7 to "ye", 8 to "e", 9 to "a", 10 to "a", 20 to "ye", 30 to "a", 40 to "a", 50 to "ye")
private val AT = mapOf(0 to "da", 1 to "de", 2 to "de", 3 to "te", 4 to "te", 5 to "te", 6 to "da", 7 to "de", 8 to "de", 9 to "da", 10 to "da", 20 to "de", 30 to "da", 40 to "ta", 50 to "de")

/** "10:00'a"; [shown] is the clock as the phone writes it. Other languages keep the bare clock. */
internal fun hourTo(
    t: LocalTime,
    shown: String,
    turkish: Boolean,
): String = if (turkish) shown + "'" + TO.getValue(lastSpoken(t)) else shown

/** "10:00'da". */
internal fun hourAt(
    t: LocalTime,
    shown: String,
    turkish: Boolean,
): String = if (turkish) shown + "'" + AT.getValue(lastSpoken(t)) else shown
