package dev.clavent.health

import android.content.Context
import dev.clavent.diag.DiagLog
import dev.clavent.signal.DaySeries
import dev.clavent.signal.Move
import dev.clavent.signal.PairDays
import dev.clavent.signal.Pairing
import dev.clavent.signal.Settled
import dev.clavent.signal.Suspicion
import dev.clavent.signal.Twice
import dev.clavent.signal.TwiceMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where the weekly looks keep their notes: which pair, which way, since when. That says something about a person, so the file is sealed. */
interface FoundStore {
    fun read(): TwiceMemory

    fun write(memory: TwiceMemory)

    /** Settled, and not yet said in a notification. */
    var unsaid: Set<String>
}

class MemoryFoundStore(private var memory: TwiceMemory = TwiceMemory()) : FoundStore {
    override var unsaid: Set<String> = emptySet()

    override fun read() = memory

    override fun write(memory: TwiceMemory) {
        this.memory = memory
    }
}

class SharedFoundStore(
    context: Context,
    private val cipher: FieldCipher,
) : FoundStore {
    private val prefs = context.getSharedPreferences("health_found", Context.MODE_PRIVATE)

    override var unsaid: Set<String>
        get() = open(UNSAID).toSet()
        set(value) = seal(UNSAID, value.toList())

    /** An unreadable file (the key is gone) only means the looks begin again. */
    override fun read(): TwiceMemory = open(MEMORY).fold(TwiceMemory()) { m, line -> runCatching { m.with(line.split('\t')) }.getOrDefault(m) }

    private fun TwiceMemory.with(f: List<String>): TwiceMemory =
        when (f[0]) {
            LOOKED -> copy(looked = LocalDate.parse(f[1]))
            WAITING -> copy(waiting = waiting + (f[1] to Suspicion(f[2] == UP, LocalDate.parse(f[3]))))
            SETTLED -> copy(settled = settled + (f[1] to Settled(f[2] == UP, LocalDate.parse(f[3]), LocalDate.parse(f[4]))))
            HIDDEN -> copy(hidden = hidden + f[1])
            else -> this
        }

    override fun write(memory: TwiceMemory) {
        fun way(up: Boolean) = if (up) UP else DOWN
        val rows =
            listOfNotNull(memory.looked?.let { listOf(LOOKED, "$it") }) +
                memory.waiting.map { (k, v) -> listOf(WAITING, k, way(v.up), "${v.since}") } +
                memory.settled.map { (k, v) -> listOf(SETTLED, k, way(v.up), "${v.since}", "${v.told}") } +
                memory.hidden.map { listOf(HIDDEN, it) }
        seal(MEMORY, rows.map { it.joinToString("\t") })
    }

    private fun open(key: String): List<String> =
        prefs.getString(key, null)?.let { runCatching { cipher.decrypt(it) }.getOrNull() }?.lines()?.filter { it.isNotBlank() }.orEmpty()

    private fun seal(
        key: String,
        lines: List<String>,
    ) = prefs.edit().putString(key, cipher.encrypt(lines.joinToString("\n"))).apply()

    private companion object {
        const val MEMORY = "looks"
        const val UNSAID = "unsaid"
        const val LOOKED = "looked"
        const val WAITING = "waiting"
        const val SETTLED = "settled"
        const val HIDDEN = "hidden"
        const val UP = "+"
        const val DOWN = "-"
    }
}

/** What the page shows about the pairs, each in exactly one place. */
data class FoundState(
    val today: LocalDate,
    val links: List<PairDays>,
    val moves: List<Move>,
    /** Looks like something; which way is not said before it is confirmed. */
    val waiting: List<Pairing>,
    /** Too few common days so far, and how many there are. */
    val few: List<Pair<Pairing, Int>>,
    /** Enough days, and nothing in them. */
    val nothing: List<Pair<Pairing, Int>>,
    /** "Bunu gösterme", as their keys. */
    val hidden: List<String> = emptyList(),
) {
    val quiet: Boolean get() = links.isEmpty() && moves.isEmpty()
}

/** The one thing Today mentions. */
data class FoundNews(
    val link: PairDays? = null,
    val move: Move? = null,
)

/** ADR-0113 slice 6: one look a week at what goes together and what moved, on the phone and without a model. */
class HealthFinder(
    private val repo: HealthRepo,
    private val book: HealthBook,
    private val tracked: (HealthMetric) -> Boolean,
    private val store: FoundStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** False: not now, ask again. */
    private val say: () -> Boolean,
) {
    private val ticks = MutableStateFlow(0)
    val version: StateFlow<Int> = ticks

    private fun today() = HealthDay.of(clock(), zone())

    /** Safe to call any time; the days are read only when a week has passed. */
    suspend fun refresh() {
        try {
            val memory = store.read()
            val today = today()
            if (memory.looked == null || memory.looked!! > today || memory.looked!!.plusDays(WEEK) <= today) {
                val next = Twice.look(series(), today, memory)
                store.write(next)
                val fresh = next.settled.filter { (k, v) -> memory.settled[k]?.told != v.told }.keys
                if (fresh.isNotEmpty()) store.unsaid += fresh
                ticks.value++
            }
            if (store.unsaid.isNotEmpty() && say()) store.unsaid = emptySet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.error("health", "weekly look failed", e)
        }
    }

    /** One number a day of every series a pair is made of. Only cuff readings of the morning stand for the blood pressure. */
    private suspend fun series(): Map<String, DaySeries> {
        val now = clock()
        val from = now - DAYS * DAY_MS
        val z = zone()
        val metrics =
            METRICS.filter(tracked).associate { m ->
                val rows = repo.between(m, from, now).filter { it.judged }
                val used = if (m == HealthMetric.BLOOD_PRESSURE) rows.filter { Instant.ofEpochMilli(it.takenAt).atZone(z).hour < NOON } else rows
                m.key to DaySeries(m.key, HealthDay.byDay(used, z), adds = m == HealthMetric.STEPS || m == HealthMetric.WATER)
            }
        val stress =
            book.entries(EntryType.STRESS, from, now).filter { it.score != null }.groupBy { HealthDay.of(it.at, z) }
                .mapValues { (_, l) -> l.map { it.score!!.toDouble() }.average() }
        return metrics + (STRESS to DaySeries(STRESS, stress))
    }

    suspend fun state(): FoundState {
        val all = series()
        val memory = store.read()
        val today = today()
        val open = Twice.PAIRS.filter { it.key !in memory.hidden && it.cause in all && it.effect in all }
        val links = open.mapNotNull { Twice.shown(all, it, today, memory) }
        val rest = open - links.map { it.pairing }.toSet()
        val waiting = rest.filter { it.key in memory.waiting }
        val counted = (rest - waiting.toSet()).map { it to Twice.counted(all, it, today) }.sortedByDescending { it.second }
        val (enough, few) = counted.partition { it.second >= Twice.MIN_DAYS }
        return FoundState(today, links, Twice.moved(all, today, memory), waiting, few, enough, memory.hidden.sorted())
    }

    /** Null while nothing was ever settled; then no record is read. */
    suspend fun news(): FoundNews? {
        val memory = store.read()
        if ((memory.settled.keys - memory.hidden).isEmpty()) return null
        val s = state()
        return s.links.firstOrNull()?.let { FoundNews(link = it) } ?: s.moves.firstOrNull()?.let { FoundNews(move = it) }
    }

    /** "Bunu gösterme": it never comes back by itself. */
    fun hide(key: String) = change { it.copy(hidden = it.hidden + key) }

    fun show(key: String) = change { it.copy(hidden = it.hidden - key) }

    private fun change(edit: (TwiceMemory) -> TwiceMemory) {
        store.write(edit(store.read()))
        store.unsaid = store.unsaid - store.read().hidden
        ticks.value++
    }

    companion object {
        const val STRESS = "stress"
        private const val WEEK = 7L
        private const val NOON = 12
        private const val DAY_MS = 86_400_000L

        /** Twelve weeks for a pair; a move needs its confirmed fortnight and the eight weeks before it, told for eight more. */
        private const val DAYS = 160L
        val METRICS =
            listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE, HealthMetric.SLEEP, HealthMetric.STEPS, HealthMetric.WATER, HealthMetric.SPO2)
    }
}
