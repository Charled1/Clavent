package dev.clavent.health

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/** Where [WaterMemory] is kept between wakes. */
interface WaterStore {
    fun read(): WaterMemory

    fun write(memory: WaterMemory)
}

class MemoryWaterStore(private var memory: WaterMemory = WaterMemory()) : WaterStore {
    override fun read() = memory

    override fun write(memory: WaterMemory) {
        this.memory = memory
    }
}

/** Today's water for the home screen part. */
data class WaterToday(
    val ml: Double,
    val goalMl: Double?,
    val lastAt: Long?,
)

/** ADR-0099: the water questions and their answers. Every amount written here is one the user tapped. */
class WaterDesk(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val store: WaterStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val evening: () -> Int = { WaterPlan.EVENING },
) {
    private val lock = Mutex()

    private suspend fun rows(now: Long) = repo.between(HealthMetric.WATER, now - (WaterPlan.LEARN_DAYS + 1) * DAY_MS, now)

    private fun asks() = prefs.tracked(HealthMetric.WATER) && prefs.waterAsk()

    /** The question to show now; remembers it, so one left alone is counted when it goes. */
    suspend fun look(): WaterAsk? =
        lock.withLock {
            val now = clock()
            if (!asks()) {
                store.write(store.read().copy(shown = null))
                return@withLock null
            }
            val rows = rows(now)
            val memory = store.read()
            val ask = WaterPlan.showing(rows, memory, prefs.goal(HealthMetric.WATER), now, zone(), evening())
            store.write(WaterPlan.settle(memory, rows, ask, now))
            ask
        }

    /** The next moment to look again; null while water is not tracked. With the questions off only midnight is left (the home screen part starts over). */
    suspend fun nextWake(): Long? {
        if (!prefs.tracked(HealthMetric.WATER)) return null
        val now = clock()
        if (!asks()) return Instant.ofEpochMilli(now).atZone(zone()).toLocalDate().plusDays(1).atStartOfDay(zone()).toInstant().toEpochMilli()
        return WaterPlan.nextWake(rows(now), now, zone(), evening())
    }

    suspend fun today(): WaterToday? {
        if (!prefs.tracked(HealthMetric.WATER)) return null
        val now = clock()
        val rows = rows(now).filter { sameDay(it.takenAt, now) }
        return WaterToday(rows.sumOf { it.reading.v1 }, prefs.goal(HealthMetric.WATER), rows.maxOfOrNull { it.takenAt })
    }

    suspend fun add(glasses: Int = 1): Boolean =
        lock.withLock {
            if (!prefs.tracked(HealthMetric.WATER)) return@withLock false
            HealthToday.addWater(repo, clock(), zone(), glasses * HealthToday.GLASS_ML)
            true
        }

    /** [glasses] drunk at the question [dueAt]; 0 = none. The second tap on the same question writes nothing. */
    suspend fun drank(
        dueAt: Long,
        glasses: Int,
    ) = answer(dueAt) { if (glasses > 0) HealthToday.addWater(repo, clock(), zone(), glasses * HealthToday.GLASS_ML) }

    /** The evening answer: the day had [glasses] in all; null = what is written is right. A lower number removes nothing. */
    suspend fun closeDay(
        dueAt: Long,
        glasses: Int?,
    ) = answer(dueAt) {
        val now = clock()
        val missing = (glasses ?: 0) * HealthToday.GLASS_ML - HealthToday.todayTotal(rows(now), now, zone())
        if (missing > 0 && sameDay(dueAt, now)) HealthToday.addWater(repo, now, zone(), missing, WaterPlan.DAY_FILL)
    }

    /** The evening question as it stands, for the sheet it opens; null when the day is over or already answered. */
    suspend fun day(dueAt: Long): WaterAsk.Day? {
        val now = clock()
        if (!prefs.tracked(HealthMetric.WATER) || !sameDay(dueAt, now)) return null
        return WaterPlan.showing(rows(now), store.read(), prefs.goal(HealthMetric.WATER), now, zone(), evening()) as? WaterAsk.Day
    }

    private suspend fun answer(
        dueAt: Long,
        write: suspend () -> Unit,
    ) = lock.withLock {
        val memory = store.read()
        if (dueAt in memory.answered || !prefs.tracked(HealthMetric.WATER)) return@withLock
        write()
        store.write(memory.copy(answered = memory.answered + dueAt))
    }

    private fun sameDay(
        a: Long,
        b: Long,
    ) = Instant.ofEpochMilli(a).atZone(zone()).toLocalDate() == Instant.ofEpochMilli(b).atZone(zone()).toLocalDate()

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
