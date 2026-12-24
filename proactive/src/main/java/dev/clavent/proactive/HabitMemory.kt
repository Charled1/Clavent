package dev.clavent.proactive

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * What the habit suggestions remember between runs, per pattern key (`app:<pkg>`, `chat:<folded text>`,
 * `tool:<name>`): the day one card was last shown (the one-a-day rate limit), snooze-until dates ("Şimdi
 * değil"), patterns the user never wants again ("Bir daha önerme") and patterns already turned into tasks.
 * Dates are ISO strings so the stored form stays a plain JSON map.
 */
data class HabitMemory(
    val lastShownDate: String? = null,
    val snoozedUntil: Map<String, String> = emptyMap(),
    val neverKeys: Set<String> = emptySet(),
    val acceptedKeys: Set<String> = emptySet(),
)

/** Pure [HabitMemory] updates and its JSON codec (the prefs value the app persists). */
object HabitMemoryCodec {
    const val SNOOZE_DAYS = 7L

    @Serializable
    private data class Stored(
        val lastShownDate: String? = null,
        val snoozedUntil: Map<String, String> = emptyMap(),
        val neverKeys: Set<String> = emptySet(),
        val acceptedKeys: Set<String> = emptySet(),
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun decode(text: String?): HabitMemory =
        text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { json.decodeFromString(Stored.serializer(), it) }.getOrNull() }
            ?.let { HabitMemory(it.lastShownDate, it.snoozedUntil, it.neverKeys, it.acceptedKeys) }
            ?: HabitMemory()

    fun encode(memory: HabitMemory): String =
        json.encodeToString(
            Stored.serializer(),
            Stored(memory.lastShownDate, memory.snoozedUntil, memory.neverKeys, memory.acceptedKeys),
        )

    /** A card went out today: stamps the rate-limit day and drops expired snoozes. */
    fun shown(
        memory: HabitMemory,
        today: LocalDate,
    ): HabitMemory = memory.copy(lastShownDate = today.toString(), snoozedUntil = pruned(memory.snoozedUntil, today))

    /** "Şimdi değil": the pattern stays quiet for [SNOOZE_DAYS] days, then may be proposed again. */
    fun snoozed(
        memory: HabitMemory,
        key: String,
        today: LocalDate,
    ): HabitMemory {
        val until = pruned(memory.snoozedUntil, today) + (key to today.plusDays(SNOOZE_DAYS).toString())
        return memory.copy(snoozedUntil = until)
    }

    /** "Bir daha önerme": the pattern never comes back. */
    fun never(
        memory: HabitMemory,
        key: String,
    ): HabitMemory = memory.copy(neverKeys = memory.neverKeys + key)

    /** The user set this pattern up as a task; never propose it again. */
    fun accepted(
        memory: HabitMemory,
        key: String,
    ): HabitMemory = memory.copy(acceptedKeys = memory.acceptedKeys + key)

    private fun pruned(
        until: Map<String, String>,
        today: LocalDate,
    ): Map<String, String> {
        return until.filterValues { runCatching { LocalDate.parse(it).isAfter(today) }.getOrDefault(false) }
    }
}
