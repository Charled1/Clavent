package dev.clavent.signal

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs

/** What Proaktif looks at. [setting] is the stored name; the areas are switched one by one (ADR-0100). */
@Serializable
enum class Area(val setting: String) {
    BUDGET("budget"),
    CALENDAR("calendar"),
    FUTURES("futures"),
    HEALTH("health"),
    MESSAGES("messages"),
    SCREEN("screen"),
}

/** [PHONE]: counted on the phone, never sent; its sentences are fixed ones. [MODEL]: a summary may go to the model. */
enum class Share { OFF, PHONE, MODEL }

@Serializable
enum class Measure { LIRA, USDT, MINUTES, HOURS, COUNT, GLASSES }

/** Which way is good for the user; a change the good way is no reason to interrupt. */
enum class Better { MORE, LESS, EITHER }

/** One daily number under watch. [part]: a piece of another series (a spending category), on the ruler only when it stands out. */
data class Watched(
    val area: Area,
    val series: DaySeries,
    val name: String,
    val measure: Measure,
    val better: Better,
    val part: Boolean = false,
)

@Serializable
data class DayValue(
    @Serializable(with = DateText::class) val day: LocalDate,
    val value: Double,
)

/** A record a finding rests on, as the user would recognise it. */
@Serializable
data class Evidence(
    val title: String,
    @Serializable(with = DateText::class) val day: LocalDate,
    val value: Double? = null,
    val time: String? = null,
)

@Serializable
data class Payment(
    @Serializable(with = DateText::class) val day: LocalDate,
    val label: String,
    val amount: Double,
)

data class EventRecord(
    val id: String,
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean = false,
)

/** The balance now, what still leaves it by [until], and the series that spends it. */
data class BalanceNow(
    val now: Double,
    val spend: DaySeries,
    val payments: List<Payment>,
    val until: LocalDate,
)

/** Everything one look reads; an area that is off is simply missing. */
data class MindInputs(
    val today: LocalDate,
    val watched: List<Watched>,
    val balance: BalanceNow? = null,
    val events: List<EventRecord> = emptyList(),
    /** Series key → its single records, newest first; a series without any shows its days instead. */
    val records: Map<String, List<Evidence>> = emptyMap(),
    /** The hour of the look; a clash that is already over is no news. */
    val now: LocalDateTime? = null,
    /** The balance a finished month closed with; null while unknown. */
    val closing: (LocalDate) -> Double? = { null },
)

/** One line of "Bugün, sana göre". [position] null: not enough days yet; [value] null: nothing written today. */
@Serializable
data class RulerRow(
    val key: String,
    val area: Area,
    val name: String,
    val measure: Measure,
    val value: Double? = null,
    val position: Double? = null,
    val outside: Boolean = false,
    val days: Int = 0,
) {
    /** Low only because the day is still running; nothing to judge yet. */
    val unfinished: Boolean get() = !outside && position != null && abs(position) >= Deviations.EDGE
}

@Serializable
data class OutlookDay(
    @Serializable(with = DateText::class) val day: LocalDate,
    val low: Double,
    val mid: Double,
    val high: Double,
)

@Serializable
data class Outlook(
    val now: Double,
    val days: List<OutlookDay>,
    val payments: List<Payment>,
    val belowZero: Double,
)

@Serializable
data class LinkView(
    val cause: String,
    val causeArea: Area,
    val effect: String,
    val effectArea: Area,
    val measure: Measure,
    val lagDays: Int,
    val low: List<Double>,
    val high: List<Double>,
) {
    val gap: Double get() = Stats.median(high) - Stats.median(low)
}

/** [CHANGE]: a level that moved. [SHORTFALL]: the month may end below zero. [CLASH]: two events at once. [THOUGHT]: the model's own. */
@Serializable
enum class FindingKind { CHANGE, SHORTFALL, CLASH, THOUGHT }

@Serializable
data class Finding(
    val id: String,
    val area: Area,
    val kind: FindingKind,
    val name: String,
    val priority: Priority,
    val measure: Measure? = null,
    val part: DayPart = DayPart.ALL,
    val before: Double = 0.0,
    val after: Double = 0.0,
    /** The chance of seeing this by luck; null where there is nothing to test. */
    val chance: Double? = null,
    val days: Int = 0,
    val dueIn: Int? = null,
    /** What it comes to in a month, in [measure]. */
    val monthly: Double? = null,
    val trust: Double = 1.0,
    val used: Int = 0,
    val answered: Int = 0,
    val values: List<DayValue> = emptyList(),
    val normalLow: Double? = null,
    val normalHigh: Double? = null,
    val evidence: List<Evidence> = emptyList(),
) {
    val value: Double get() = priority.value * trust

    /** Changes when the finding itself does, not with every new record. */
    val print: String get() = "$id/${Math.round(value * PRINT_STEPS)}"

    private companion object {
        const val PRINT_STEPS = 10
    }
}

/** An event of the coming days, for the model's cross-reading. */
@Serializable
data class AgendaItem(
    val id: String,
    val title: String,
    @Serializable(with = DateText::class) val day: LocalDate,
    val time: String?,
)

/** What one look found; stored whole so the screen opens at once. */
@Serializable
data class MindView(
    @Serializable(with = DateText::class) val day: LocalDate,
    val at: Long,
    val ruler: List<RulerRow> = emptyList(),
    val outlook: Outlook? = null,
    val link: LinkView? = null,
    /** Best first. */
    val findings: List<Finding> = emptyList(),
    val top: String? = null,
    val agenda: List<AgendaItem> = emptyList(),
) {
    val best: Finding? get() = findings.firstOrNull { it.id == top }
}
