package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId

/** One thing to do on the way: [move] is a step of `screen_do`, [spot] a value to read. */
@Serializable
data class WatchStep(
    val move: JsonObject? = null,
    val spot: WatchSpot? = null,
)

/** The way through the watch's own app to its numbers, learned once and walked by the phone. It holds no value. */
@Serializable
data class WatchPath(
    val name: String,
    val pkg: String,
    val steps: List<WatchStep>,
)

@Serializable
data class WatchMemory(
    /** The user let the agent look at the watch app's screens while it learns. */
    val allowed: Boolean = false,
    val path: WatchPath? = null,
    /** The last walk that came to its end, and what it brought. */
    val readAt: Long? = null,
    val brought: List<String> = emptyList(),
    /** The screens no longer look as they did; nothing is read until it is learned again. */
    val lost: Boolean = false,
) {
    val metrics: List<HealthMetric> get() = path?.steps.orEmpty().mapNotNull { HealthMetric.byKey(it.spot?.metric) }.distinct()
}

interface WatchStore {
    fun read(): WatchMemory

    fun write(memory: WatchMemory)

    val version: StateFlow<Int>
}

class MemoryWatchStore(private var memory: WatchMemory = WatchMemory()) : WatchStore {
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override fun read() = memory

    override fun write(memory: WatchMemory) {
        this.memory = memory
        ticks.value++
    }
}

class SharedWatchStore(
    context: Context,
    private val cipher: FieldCipher,
) : WatchStore {
    private val prefs = context.getSharedPreferences("health_watch", Context.MODE_PRIVATE)
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    /** An unreadable file is a watch that was never learned, and asks for the permission again. */
    override fun read() = prefs.getString(ALL, null)?.let { runCatching { JSON.decodeFromString(WatchMemory.serializer(), cipher.decrypt(it)) }.getOrNull() } ?: WatchMemory()

    override fun write(memory: WatchMemory) {
        prefs.edit().putString(ALL, cipher.encrypt(JSON.encodeToString(WatchMemory.serializer(), memory))).apply()
        ticks.value++
    }

    private companion object {
        const val ALL = "all"
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** A value as it stood on the screen; [takenAt] null when the app shows no time next to it. */
data class WatchValue(
    val metric: HealthMetric,
    val reading: Reading,
    val takenAt: Long?,
)

/** Keeps the learned way and writes what it brings. Which app the watch has is nobody's business but the user's. */
class WatchDesk(
    private val repo: HealthRepo,
    private val prefs: HealthPrefs,
    private val store: WatchStore,
    val clock: () -> Long = System::currentTimeMillis,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    val version: StateFlow<Int> get() = store.version

    fun state(): WatchMemory = store.read()

    fun wants(m: HealthMetric) = prefs.tracked(m)

    /** Only the user's tap calls this. Taking it back leaves nothing to walk. */
    fun allow(on: Boolean) = store.write(if (on) store.read().copy(allowed = true) else WatchMemory())

    fun learned(path: WatchPath) = store.write(store.read().copy(path = path, readAt = null, brought = emptyList(), lost = false))

    fun forget() = store.write(store.read().copy(path = null, readAt = null, brought = emptyList(), lost = false))

    fun lost() = store.write(store.read().copy(lost = true))

    /** Writes the values that are new and says which ones. [confirm] asks where the user wants to be asked before saving. */
    suspend fun keep(
        name: String,
        values: List<WatchValue>,
        /** False when the walk stopped on its way. */
        whole: Boolean = true,
        confirm: suspend (WatchValue) -> Boolean,
    ): List<HealthMetric> {
        val fresh =
            values.filter { v ->
                prefs.tracked(v.metric) && !known(name, v) &&
                    (prefs.auto(v.metric) || confirm(v)).also { yes ->
                        if (yes) repo.upsert(Measurement(metric = v.metric, takenAt = v.takenAt ?: clock(), reading = v.reading, source = name, timeKnown = v.takenAt != null))
                    }
            }
        if (whole) store.write(store.read().copy(readAt = clock(), brought = values.map { it.metric.key }.distinct(), lost = false))
        return fresh.map { it.metric }
    }

    /** The app goes on showing its last value: the same number without a time of its own is the old one. */
    private suspend fun known(
        name: String,
        v: WatchValue,
    ): Boolean {
        val at = v.takenAt
        if (at != null) return repo.between(v.metric, at - at % MINUTE_MS, at - at % MINUTE_MS + MINUTE_MS - 1).any { it.source.equals(name, ignoreCase = true) && it.reading == v.reading }
        val last = repo.between(v.metric, clock() - LOOK_BACK, clock()).lastOrNull { it.source.equals(name, ignoreCase = true) } ?: return false
        // Steps and sleep begin anew every day, so the same number may be a new one.
        val daily = v.metric == HealthMetric.STEPS || v.metric == HealthMetric.SLEEP
        return last.reading == v.reading && (!daily || day(last.takenAt) == day(clock()))
    }

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private companion object {
        const val LOOK_BACK = 14 * 24 * 60 * MINUTE_MS
    }
}
