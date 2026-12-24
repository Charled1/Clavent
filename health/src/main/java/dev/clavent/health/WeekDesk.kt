package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** How often a measuring week comes and when it asks. The agent may change it; the user sees that and can undo it. */
data class WeekPlan(
    val everyDays: Int = MONTHLY,
    /** The day a week starts on; null = whenever it is due. */
    val weekday: DayOfWeek? = null,
    val morning: LocalTime = LocalTime.of(8, 0),
    val evening: LocalTime = LocalTime.of(21, 0),
    /** The phone says when the next week is due. */
    val offers: Boolean = true,
) {
    companion object {
        const val MONTHLY = 30
        val EVERY = 14..180
        val MORNINGS: ClosedRange<LocalTime> = LocalTime.of(4, 0)..LocalTime.of(11, 30)
        val EVENINGS: ClosedRange<LocalTime> = LocalTime.of(12, 0)..LocalTime.of(23, 30)
    }
}

/** Days and switches only, never a value. */
data class WeekMemory(
    val plan: WeekPlan = WeekPlan(),
    /** The plan before the agent's last change; null = nothing to undo. */
    val before: WeekPlan? = null,
    /** The last week that was started. */
    val start: LocalDate? = null,
    val stopped: Boolean = false,
    /** The user said "later" to the next week. */
    val restUntil: LocalDate? = null,
    /** The result of the week that began on [start] has been looked at. */
    val seen: Boolean = false,
)

interface WeekStore {
    fun read(): WeekMemory

    fun write(memory: WeekMemory)

    val version: StateFlow<Int>
}

class MemoryWeekStore(private var memory: WeekMemory = WeekMemory()) : WeekStore {
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override fun read() = memory

    override fun write(memory: WeekMemory) {
        this.memory = memory
        ticks.value++
    }
}

class SharedWeekStore(context: Context) : WeekStore {
    private val prefs = context.getSharedPreferences("health_week", Context.MODE_PRIVATE)
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override fun read() =
        WeekMemory(
            plan = prefs.getString(PLAN, null)?.let(::plan) ?: WeekPlan(),
            before = prefs.getString(BEFORE, null)?.let(::plan),
            start = date(START),
            stopped = prefs.getBoolean(STOPPED, false),
            restUntil = date(REST),
            seen = prefs.getBoolean(SEEN, false),
        )

    override fun write(memory: WeekMemory) {
        prefs.edit()
            .putString(PLAN, text(memory.plan))
            .putString(BEFORE, memory.before?.let(::text))
            .putString(START, memory.start?.toString())
            .putBoolean(STOPPED, memory.stopped)
            .putString(REST, memory.restUntil?.toString())
            .putBoolean(SEEN, memory.seen)
            .apply()
        ticks.value++
    }

    private fun date(key: String) = prefs.getString(key, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun text(p: WeekPlan) = listOf(p.everyDays, p.weekday?.value ?: 0, p.morning, p.evening, p.offers).joinToString("|")

    private fun plan(s: String): WeekPlan? =
        runCatching {
            val (every, day, morning, evening, offers) = s.split('|')
            val weekday = day.toInt().takeIf { it > 0 }?.let(DayOfWeek::of)
            WeekPlan(every.toInt(), weekday, LocalTime.parse(morning), LocalTime.parse(evening), offers.toBoolean())
        }.getOrNull()

    private companion object {
        const val PLAN = "plan"
        const val BEFORE = "before"
        const val START = "start"
        const val STOPPED = "stopped"
        const val REST = "rest"
        const val SEEN = "seen"
    }
}

/** What the phone says now about a measuring week. */
sealed interface WeekAsk {
    /** This morning or evening is due: [readings] of two are written. */
    data class Measure(val day: Int, val evening: Boolean, val readings: Int) : WeekAsk

    /** The week ended yesterday. */
    data object Result : WeekAsk

    /** The next week is due. */
    data object Offer : WeekAsk
}

/** Where a measuring week stands, for the screen and the tool. */
data class WeekState(
    val memory: WeekMemory,
    val today: LocalDate,
    /** The running one, a planned one or the last one. */
    val week: CuffWeek?,
) {
    val running: Boolean get() = week != null && !memory.stopped && today in week.start..week.end
    val planned: Boolean get() = week != null && !memory.stopped && today < week.start

    /** 1 to 7 while it runs. */
    val day: Int get() = if (running) ChronoUnit.DAYS.between(week!!.start, today).toInt() + 1 else 0
    val next: LocalDate? get() = WeekDesk.next(memory)
}

/** Runs the measuring weeks: when one starts, what it asks and when the next is due. No model is involved. */
class WeekDesk(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val store: WeekStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** A trial asks for the cuff every day itself; no week is offered beside it. */
    private val rest: () -> Boolean = { false },
) {
    val version: StateFlow<Int> get() = store.version

    private fun place() = CuffWeek.place(clock(), zone)

    suspend fun state(): WeekState {
        val memory = store.read()
        return WeekState(memory, place().first, memory.start?.let { CuffWeek.read(repo, it, zone) })
    }

    /** A new week from [day], today at the earliest; a running one goes on. */
    fun start(day: LocalDate? = null): LocalDate {
        val today = place().first
        val m = store.read()
        val old = m.start
        if (day == null && old != null && !m.stopped && today in old..old.plusDays(CuffWeek.DAYS - 1)) return old
        val from = maxOf(day ?: today, today)
        store.write(m.copy(start = from, stopped = false, restUntil = null, seen = false))
        return from
    }

    /** The running or planned week ends here; its readings stay. */
    fun stop() {
        val m = store.read()
        // One that never began leaves nothing behind.
        val gone = m.start?.let { it > place().first } == true
        store.write(if (gone) m.copy(start = null, stopped = false) else m.copy(stopped = true))
    }

    fun later() = store.write(store.read().copy(restUntil = place().first.plusDays(REST_DAYS)))

    fun seen() {
        val m = store.read()
        val end = m.start?.plusDays(CuffWeek.DAYS - 1) ?: return
        if (!m.seen && place().first > end) store.write(m.copy(seen = true))
    }

    /** The agent's change; the plan before it stays until the user undoes or keeps it. */
    fun change(plan: WeekPlan): Boolean {
        val m = store.read()
        if (plan == m.plan) return false
        store.write(m.copy(plan = plan, before = m.before ?: m.plan))
        return true
    }

    fun undo(): Boolean {
        val m = store.read()
        val back = m.before ?: return false
        store.write(m.copy(plan = back, before = null))
        return true
    }

    fun keep() = store.write(store.read().copy(before = null))

    suspend fun look(): WeekAsk? {
        if (!prefs.tracked(HealthMetric.BLOOD_PRESSURE)) return null
        val m = store.read()
        val start = m.start ?: return null
        val now = clock()
        val (today, evening) = CuffWeek.place(now, zone)
        val end = start.plusDays(CuffWeek.DAYS - 1)
        if (!m.stopped && today in start..end) {
            val from = if (evening) m.plan.evening else m.plan.morning
            if (now < at(today, from)) return null
            val slot = CuffWeek.read(repo, start, zone).slot(today, evening)
            val day = ChronoUnit.DAYS.between(start, today).toInt() + 1
            return if (slot.done) null else WeekAsk.Measure(day, evening, slot.readings)
        }
        if (now < at(today, m.plan.morning)) return null
        if (!m.stopped && !m.seen && today == end.plusDays(1)) return WeekAsk.Result
        val due = next(m) ?: return null
        val resting = m.restUntil?.let { today < it } == true
        return if (today >= due && !resting && !rest()) WeekAsk.Offer else null
    }

    /** The next moment [look] can say something new; null when nothing is planned. */
    fun nextWake(): Long? {
        if (!prefs.tracked(HealthMetric.BLOOD_PRESSURE)) return null
        val m = store.read()
        val start = m.start ?: return null
        val now = clock()
        val end = start.plusDays(CuffWeek.DAYS - 1)
        val asked =
            if (m.stopped) {
                emptyList()
            } else {
                (0 until CuffWeek.DAYS).flatMap { d ->
                    val date = start.plusDays(d)
                    // Noon and the night take an unanswered question away.
                    listOf(at(date, m.plan.morning), at(date, LocalTime.NOON), at(date, m.plan.evening), at(date.plusDays(1), NIGHT))
                }
            }
        // The result is offered for one day.
        val result = if (m.stopped || m.seen) emptyList() else listOf(1L, 2L).map { at(end.plusDays(it), m.plan.morning) }
        val offer = next(m)?.let { due -> at(maxOf(due, m.restUntil ?: due), m.plan.morning) }
        return (asked + result + listOfNotNull(offer)).filter { it > now }.minOrNull()
    }

    private fun at(
        date: LocalDate,
        time: LocalTime,
    ) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    companion object {
        private const val REST_DAYS = 3L
        private val NIGHT = LocalTime.of(4, 0)

        /** When the next week is due; null before the first one and while the offers are off. */
        fun next(m: WeekMemory): LocalDate? {
            val last = m.start?.takeIf { m.plan.offers } ?: return null
            val due = last.plusDays(m.plan.everyDays.toLong())
            return m.plan.weekday?.let { due.with(TemporalAdjusters.nextOrSame(it)) } ?: due
        }
    }
}
