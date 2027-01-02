package dev.clavent.health

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** ADR-0045 slice 2 ("ilaç ve takviye", user decision 2026-12-05). */
enum class MedKind(val key: String) {
    MEDICINE("medicine"),
    SUPPLEMENT("supplement"),
    ;

    companion object {
        fun byKey(k: String?) = entries.firstOrNull { it.key == k?.trim()?.lowercase() }
    }
}

/** How often: every day, on given weekdays, or every N days counted from the start date. */
sealed interface MedFrequency {
    fun text(): String

    data object Daily : MedFrequency {
        override fun text() = "daily"
    }

    data class Days(val days: Set<DayOfWeek>) : MedFrequency {
        override fun text() = "days:" + days.sorted().joinToString(",") { it.name.take(3).lowercase() }
    }

    data class EveryNDays(val n: Int) : MedFrequency {
        override fun text() = "every:$n"
    }

    companion object {
        /** "daily", "days:mon,thu", "every:3". */
        fun parse(s: String): Result<MedFrequency> =
            runCatching {
                val t = s.trim().lowercase()
                when {
                    t == "daily" -> Daily
                    t.startsWith("days:") -> {
                        val days =
                            t.removePrefix("days:").split(',').map { d ->
                                DayOfWeek.entries.firstOrNull { it.name.take(3).lowercase() == d.trim().take(3) }
                                    ?: throw IllegalArgumentException("unknown day \"$d\"; use mon,tue,wed,thu,fri,sat,sun")
                            }
                        require(days.isNotEmpty()) { "no days" }
                        Days(days.toSet())
                    }
                    t.startsWith("every:") -> {
                        val n = t.removePrefix("every:").trim().toIntOrNull()
                        require(n != null && n in 1..90) { "every:N needs N between 1 and 90" }
                        EveryNDays(n)
                    }
                    else -> throw IllegalArgumentException("schedule must be daily, days:mon,thu or every:N")
                }
            }

        /** "09:15, 21:00" → sorted times. */
        fun times(s: String): Result<List<LocalTime>> =
            runCatching {
                val list = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { LocalTime.parse(if (it.length == 4) "0$it" else it) }
                require(list.isNotEmpty() && list.size <= 6) { "give 1 to 6 times like 09:15" }
                list.distinct().sorted()
            }.recoverCatching { throw IllegalArgumentException("times must look like 09:15 or 09:15,21:00") }
    }
}

data class Med(
    val id: Long = 0,
    val kind: MedKind,
    val name: String,
    val dose: String,
    val frequency: MedFrequency,
    val times: List<LocalTime>,
    val start: LocalDate,
    val end: LocalDate? = null,
    val note: String? = null,
) {
    fun activeOn(day: LocalDate) = !day.isBefore(start) && (end == null || !day.isAfter(end))
}

enum class DoseStatus { TAKEN, SKIPPED }

data class DoseLog(
    val id: Long = 0,
    val medId: Long,
    val dueAt: Long,
    val status: DoseStatus,
    val at: Long,
)

/** A dose as the screen sees it. MISSED: no answer two hours after its time. */
enum class DoseState { UPCOMING, DUE, TAKEN, SKIPPED, MISSED }

object MedSchedule {
    const val MISSED_AFTER_MS = 2 * 60 * 60_000L
    const val SNOOZE_MS = 30 * 60_000L

    private fun onDay(
        med: Med,
        day: LocalDate,
    ): Boolean =
        med.activeOn(day) &&
            when (val f = med.frequency) {
                MedFrequency.Daily -> true
                is MedFrequency.Days -> day.dayOfWeek in f.days
                is MedFrequency.EveryNDays -> ChronoUnit.DAYS.between(med.start, day) % f.n == 0L
            }

    /** Due times of [med] in [from, to), oldest first. */
    fun dues(
        med: Med,
        from: Long,
        to: Long,
        zone: ZoneId,
    ): List<Long> {
        var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(to).atZone(zone).toLocalDate()
        val out = mutableListOf<Long>()
        while (!day.isAfter(last)) {
            if (onDay(med, day)) {
                med.times.forEach { t ->
                    val ms = day.atTime(t).atZone(zone).toInstant().toEpochMilli()
                    if (ms in from until to) out += ms
                }
            }
            day = day.plusDays(1)
        }
        return out
    }

    /** The earliest dose at or after [now] among [meds] (looking up to 100 days ahead), or null. */
    fun next(
        meds: List<Med>,
        now: Long,
        zone: ZoneId,
    ): Pair<Med, Long>? = meds.mapNotNull { m -> dues(m, now, now + 100 * 86_400_000L, zone).firstOrNull()?.let { m to it } }.minByOrNull { it.second }

    fun state(
        medId: Long,
        due: Long,
        logs: List<DoseLog>,
        now: Long,
    ): DoseState {
        logs.firstOrNull { it.medId == medId && it.dueAt == due }?.let { return if (it.status == DoseStatus.TAKEN) DoseState.TAKEN else DoseState.SKIPPED }
        return when {
            now < due -> DoseState.UPCOMING
            now <= due + MISSED_AFTER_MS -> DoseState.DUE
            else -> DoseState.MISSED
        }
    }

    /** Percent of doses due in [from, now] that were taken; null when none was due. One that still waits for its answer counts neither way. */
    fun adherence(
        med: Med,
        logs: List<DoseLog>,
        from: Long,
        now: Long,
        zone: ZoneId,
    ): Int? {
        val due = dues(med, from, now + 1, zone).filter { state(med.id, it, logs, now) != DoseState.DUE }
        if (due.isEmpty()) return null
        val taken = due.count { d -> logs.any { it.medId == med.id && it.dueAt == d && it.status == DoseStatus.TAKEN } }
        return taken * 100 / due.size
    }
}
