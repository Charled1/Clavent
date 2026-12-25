package dev.clavent.health

import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.sqrt
import kotlin.random.Random

/** What the phone says now about a trial. None of these holds a value or an interim result. */
sealed interface TrialAsk {
    /** Today's part. [on] false: the first day of a week as before. */
    data class Cue(
        val setup: TrialSetup,
        val on: Boolean,
        val day: Int,
    ) : TrialAsk

    /** A measurement is missing, or whether [asked] was kept, or both. */
    data class Check(
        val setup: TrialSetup,
        val measure: Boolean,
        val asked: LocalDate?,
        val day: Int,
    ) : TrialAsk

    data object Result : TrialAsk
}

/** Everything a page needs about one trial. [measured]: the changed or usual days whose effect was measured. */
data class TrialView(
    val trial: Trial,
    val today: LocalDate,
    val measured: Set<LocalDate>,
    /** Null while it runs: nothing is hinted before the end. */
    val result: TrialResult? = null,
) {
    val day: Int? get() = trial.number(today)

    /** Yesterday, when it was a day with the change and nobody said whether it was kept. */
    val asked: LocalDate? get() = today.minusDays(1).takeIf { trial.end == null && trial.on(it) && it !in trial.done }

    val resumes: LocalDate? get() = trial.starts.firstOrNull { it > today }
}

data class TrialState(
    val memory: TrialMemory,
    val today: LocalDate,
    val running: TrialView?,
    /** The newest first, stopped ones among them. */
    val past: List<TrialView>,
)

/** Runs the small trials (ADR-0113): the coin, the days, the questions and the end. No model is involved. */
class TrialDesk(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val store: TrialStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** The measuring week asks for the same readings itself. */
    private val weekAsks: suspend () -> Boolean = { false },
    private val coin: () -> Boolean = Random::nextBoolean,
) {
    val version: StateFlow<Int> get() = store.version

    private fun place() = CuffWeek.place(clock(), zone)

    private fun today() = place().first

    private fun ms(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    fun running(): Trial? = store.read().trials.lastOrNull()?.takeIf { it.running(today()) }

    // -- setting up ----------------------------------------------------------------------------------------------

    fun draft(
        setup: TrialSetup,
        byAgent: Boolean = false,
    ): Boolean {
        if (!setup.valid) return false
        store.write(store.read().copy(draft = setup, fresh = byAgent))
        return true
    }

    fun opened() {
        val m = store.read()
        if (m.fresh) store.write(m.copy(fresh = false))
    }

    fun drop() = store.write(store.read().copy(draft = null, fresh = false))

    /** Only the button on the screen calls this. Today is the first day while its part still lies ahead, otherwise tomorrow. */
    fun start(): Trial? {
        val m = store.read()
        val setup = m.draft?.takeIf { it.valid && prefs.tracked(it.outcome.metric) }
        if (setup == null || running() != null) return null
        val today = today()
        val first = if (clock() < at(today, cue(setup.topic, setup.value))) today else today.plusDays(1)
        val order = Trial.order(setup.weeks, coin)
        val t = Trial(setup, order, order.indices.map { first.plusDays(it * Trial.WEEK) })
        store.write(TrialMemory(trials = m.trials + t))
        return t
    }

    // -- while it runs -------------------------------------------------------------------------------------------

    private fun edit(change: (Trial) -> Trial) {
        val m = store.read()
        val last = m.trials.lastOrNull() ?: return
        store.write(m.copy(trials = m.trials.dropLast(1) + change(last)))
    }

    fun answer(
        day: LocalDate,
        yes: Boolean,
    ) = edit { t -> if (t.on(day)) t.copy(done = t.done + (day to yes)) else t }

    /** A week off: the week that was broken off is done again from its first day. */
    fun rest(): Boolean {
        val t = running() ?: return false
        val today = today()
        val from = t.weekOf(today) ?: return false
        if (t.rests >= RESTS) return false
        val again = today.plusDays(Trial.WEEK)
        edit { it.copy(starts = it.starts.take(from) + (from until it.starts.size).map { i -> again.plusDays((i - from) * Trial.WEEK) }, rests = it.rests + 1) }
        return true
    }

    fun stop(why: TrialEnd = TrialEnd.STOPPED) {
        if (running() != null) edit { it.copy(end = why, seen = true) }
    }

    fun seen() {
        val t = store.read().trials.lastOrNull() ?: return
        if (t.finished(today()) && !t.seen) edit { it.copy(seen = true) }
    }

    /** Four more weeks for a trial that could not say anything; once. */
    fun extend(): Boolean {
        val t = store.read().trials.lastOrNull()?.takeIf { it.finished(today()) && !it.extended && it.order.size <= MOST_EXTENDED } ?: return false
        val more = Trial.order(EXTRA, coin)
        val first = today().plusDays(1)
        edit { t.copy(order = t.order + more, starts = t.starts + more.indices.map { first.plusDays(it * Trial.WEEK) }, extended = true, seen = false) }
        return true
    }

    // -- reading it ----------------------------------------------------------------------------------------------

    /** The outcome's value by the day it was measured on. */
    private suspend fun values(t: Trial): Map<LocalDate, Double> {
        // The night after the last day still belongs to it.
        val rows = repo.between(t.setup.outcome.metric, ms(t.first), ms(t.lastMeasured.plusDays(2))).filter { it.judged }
        if (t.setup.outcome != TrialOutcome.PRESSURE) return HealthDay.byDay(rows, zone)
        return rows.groupBy { CuffWeek.place(it.takenAt, zone) }.filterKeys { it.second == t.setup.evening }
            .map { (at, l) -> at.first to l.map { it.reading.v1 }.average() }.toMap()
    }

    private suspend fun view(
        t: Trial,
        today: LocalDate,
    ): TrialView {
        val values = values(t)
        val weeks = t.starts.map { s -> (0 until Trial.WEEK).map { s.plusDays(it) } }
        val measured = weeks.flatten().filter { it.plusDays(t.setup.lag) in values }.toSet()
        if (!t.finished(today)) return TrialView(t, today, measured)
        val kept = weeks.flatten().filter { t.on(it) }.mapNotNull { t.done[it] }
        val done = kept.takeIf { it.isNotEmpty() }?.let { l -> l.count { it }.toDouble() / l.size }
        val result =
            TrialMath.judge(
                t.order.zip(weeks) { on, days -> on to days.map { values[it.plusDays(t.setup.lag)] } },
                t.setup.outcome,
                done,
                looked = if (t.extended) 2 else 1,
            )
        return TrialView(t, today, measured, result)
    }

    suspend fun state(): TrialState {
        endOnDanger()
        val m = store.read()
        val today = today()
        val (now, past) = m.trials.map { view(it, today) }.partition { it.trial.running(today) }
        return TrialState(m, today, now.lastOrNull(), past.reversed())
    }

    /** How much the user's own days differ; the usual spread until there are enough of them. */
    suspend fun spread(setup: TrialSetup): Double {
        val today = today()
        val metric = setup.outcome.metric
        val rows = repo.between(metric, ms(today.minusDays(OWN_DAYS)), clock()).filter { it.judged }
        val days =
            if (setup.outcome == TrialOutcome.PRESSURE) {
                rows.groupBy { CuffWeek.place(it.takenAt, zone) }.filterKeys { it.second == setup.evening }.values.map { l -> l.map { it.reading.v1 }.average() }
            } else {
                HealthDay.byDay(rows, zone).values.toList()
            }
        if (days.size < OWN_LEAST) return setup.outcome.spread
        val mean = days.average()
        return sqrt(days.sumOf { (it - mean) * (it - mean) } / (days.size - 1)).coerceAtLeast(setup.outcome.spread / 2)
    }

    /** Two readings past a fixed danger limit end it: then a doctor decides, not a habit. */
    private suspend fun endOnDanger() {
        val t = running() ?: return
        val rows = repo.between(t.setup.outcome.metric, ms(t.first), clock()).filter { it.judged }
        if (rows.count { Danger.side(it.metric, it.reading) != null } >= DANGERS) stop(TrialEnd.DANGER)
    }

    // -- what it says --------------------------------------------------------------------------------------------

    suspend fun look(): TrialAsk? {
        endOnDanger()
        val t = store.read().trials.lastOrNull()?.takeIf { it.end == null && prefs.tracked(it.setup.outcome.metric) } ?: return null
        val now = clock()
        val (today, evening) = place()
        if (t.finished(today)) return TrialAsk.Result.takeIf { !t.seen && now >= at(today, MORNING) }
        val day = t.number(today) ?: t.number(today.minusDays(1)) ?: return null
        val asked = today.minusDays(1).takeIf { !evening && t.on(it) && it !in t.done }
        // Sleep and pulse come by themselves; only the cuff waits for the user.
        val due = t.setup.outcome == TrialOutcome.PRESSURE && t.setup.evening == evening && t.weekOf(today.minusDays(t.setup.lag)) != null
        val measure = due && !weekAsks() && today !in values(t)
        if ((asked != null || measure) && now >= at(today, if (evening) EVENING else MORNING)) return TrialAsk.Check(t.setup, measure, asked, day)
        val number = t.number(today) ?: return null
        val said = t.on(today) || (number - 1) % Trial.WEEK.toInt() == 0
        return if (said && now >= at(today, cue(t.setup.topic, t.setup.value))) TrialAsk.Cue(t.setup, t.on(today), number) else null
    }

    /** The next moment [look] can say something new. */
    fun nextWake(): Long? {
        val t = store.read().trials.lastOrNull()?.takeIf { it.end == null && prefs.tracked(it.setup.outcome.metric) && !it.seen } ?: return null
        val now = clock()
        val times = listOf(MORNING, LocalTime.NOON, EVENING, cue(t.setup.topic, t.setup.value))
        val today = today()
        val next = t.starts.map { at(it, MORNING) }
        return ((0L..1L).flatMap { d -> times.map { at(today.plusDays(d), it) } } + next + at(t.lastMeasured.plusDays(1), MORNING)).filter { it > now }.minOrNull()
    }

    private fun at(
        date: LocalDate,
        time: LocalTime,
    ) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    companion object {
        const val RESTS = 2
        private const val EXTRA = 4
        private const val MOST_EXTENDED = 4
        private const val DANGERS = 2
        private const val OWN_DAYS = 56L
        private const val OWN_LEAST = 10
        private val MORNING = LocalTime.of(8, 0)
        private val EVENING = LocalTime.of(21, 0)

        /** When the day's part is said: early enough to do it, never after midnight. */
        fun cue(
            topic: TrialTopic,
            value: Int,
        ): LocalTime =
            when (topic) {
                TrialTopic.BEDTIME -> LocalTime.ofSecondOfDay(((value + DAY - LEAD) % DAY) * 60L)
                TrialTopic.WALK -> LocalTime.of(18, 30)
                TrialTopic.WATER -> LocalTime.of(10, 0)
                TrialTopic.COFFEE -> LocalTime.ofSecondOfDay((value - LEAD) * 60L)
            }

        private const val DAY = 24 * 60
        private const val LEAD = 60
    }
}
