package dev.clavent.ui.home

import dev.clavent.automation.AgentTask
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.health.MetricDay
import dev.clavent.tools.calendar.CalEvent
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class TodayEventRow(
    val time: String,
    val title: String,
)

data class TodayHealthStat(
    val label: String,
    val value: String,
)

/** Today's written digest (morning or evening), already localized; null = no digest today yet. */
data class TodayDigestCard(
    val title: String,
    val body: String,
    val feedbackKey: String? = null,
    val provenance: String? = null,
)

/** The pending habit proposal from the Proactive feed, with its editor draft (Kur) payload. */
data class TodayHabitCard(
    val cardId: String,
    val kind: String,
    val patternKey: String,
    val title: String,
    val body: String,
    val draftJson: String,
)

private const val MINUTES_PER_HOUR = 60
private const val MILLILITERS_PER_LITER = 1000.0

/** When [task]'s trigger fires on [today] (daily / weekly / once only); null when it does not. */
fun taskFireTime(
    task: AgentTask,
    today: LocalDate,
): LocalTime? =
    when (task.trigger.type) {
        "daily" -> parseHm(task.trigger.time)
        "weekly" ->
            if (today.dayOfWeek.value in task.trigger.days.orEmpty()) parseHm(task.trigger.time) else null
        "once" -> {
            val at =
                task.trigger.at?.let { runCatching { LocalDateTime.parse(it.replace(' ', 'T')) }.getOrNull() }
                    ?: return null
            at.toLocalTime().takeIf { at.toLocalDate() == today }
        }
        else -> null
    }

private const val MAX_HOUR = 23
private const val MAX_MINUTE = 59

private fun parseHm(value: String?): LocalTime? =
    value
        ?.trim()
        ?.split(":")
        ?.takeIf { it.size == 2 }
        ?.let { parts ->
            val h = parts[0].toIntOrNull()
            val m = parts[1].toIntOrNull()
            if (h == null || m == null) {
                null
            } else if (h in 0..MAX_HOUR && m in 0..MAX_MINUTE) {
                LocalTime.of(h, m)
            } else {
                null
            }
        }

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Match only future reminders to a timed event. End points are exclusive. No event text leaves the device. */
internal fun reminderOverlap(
    events: List<CalEvent>?,
    tasks: List<AgentTask>,
    now: ZonedDateTime,
): String? {
    if (events.isNullOrEmpty()) return null
    return tasks.asSequence().filter { it.enabled && it.remindOnly }
        .mapNotNull { taskFireTime(it, now.toLocalDate()) }
        .map { now.toLocalDate().atTime(it).atZone(now.zone) }
        .filter { it.isAfter(now) }
        .filter { time ->
            val at = time.toInstant().toEpochMilli()
            events.any { !it.allDay && at >= it.begin && at < it.end }
        }.minOrNull()?.format(HM)
}

/** Today's timed calendar events as "HH:mm title" rows; all-day events have no meaningful start time. */
fun todayEventRows(
    events: List<CalEvent>,
    zone: ZoneId,
    limit: Int = 3,
): List<TodayEventRow> =
    events
        .filter { !it.allDay }
        .sortedBy { it.begin }
        .take(limit)
        .map { TodayEventRow(Instant.ofEpochMilli(it.begin).atZone(zone).format(HM), it.title) }

/** Localized templates of the health chips. */
data class TodayHealthLabels(
    val steps: String,
    val sleep: String,
    val water: String,
    val sleepHm: String,
    val waterL: String,
    val waterMl: String,
)

/** Steps / sleep / water chips for today from the tracked metrics, in design order; untracked ones drop out. */
fun todayHealthStats(
    days: List<MetricDay>,
    now: Long,
    zone: ZoneId,
    locale: Locale,
    labels: TodayHealthLabels,
): List<TodayHealthStat> {
    val byMetric = days.associateBy { it.metric }
    val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val total = { m: HealthMetric ->
        byMetric[m]?.week?.takeIf { rows ->
            rows.any { it.takenAt <= now && Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalDate() == date }
        }?.let { rows -> HealthToday.todayTotal(rows.filter { it.takenAt <= now }, now, zone) }
    }
    val out = mutableListOf<TodayHealthStat>()
    total(HealthMetric.STEPS)?.let { v ->
        out += TodayHealthStat(labels.steps, NumberFormat.getIntegerInstance(locale).format(v.toLong()))
    }
    total(HealthMetric.SLEEP)?.let { v ->
        val minutes = v.toInt()
        val sleepText = labels.sleepHm.format(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
        out += TodayHealthStat(labels.sleep, sleepText)
    }
    total(HealthMetric.WATER)?.let { v ->
        val text =
            if (v >= MILLILITERS_PER_LITER) {
                val liters =
                    NumberFormat.getNumberInstance(locale).apply {
                        minimumFractionDigits = 0
                        maximumFractionDigits = 1
                    }
                labels.waterL.format(liters.format(v / MILLILITERS_PER_LITER))
            } else {
                labels.waterMl.format(NumberFormat.getIntegerInstance(locale).format(v.toLong()))
            }
        out += TodayHealthStat(labels.water, text)
    }
    return out
}
