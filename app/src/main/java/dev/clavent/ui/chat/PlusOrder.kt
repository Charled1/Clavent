package dev.clavent.ui.chat

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Tasarım 5 · + sayfası: one 4-column grid, the most used tiles first (user ruling); ties keep the design order. */
object PlusOrder {
    /** The design order; also the tie order. */
    val BASE = listOf("camera", "photos", "files", "clipboard", "lists", "saved", "skills", "templates")

    private val serializer = MapSerializer(String.serializer(), Int.serializer())

    fun order(
        base: List<String>,
        counts: Map<String, Int>,
    ): List<String> = base.withIndex().sortedWith(compareBy({ -(counts[it.value] ?: 0) }, { it.index })).map { it.value }

    fun encode(counts: Map<String, Int>): String = Json.encodeToString(serializer, counts)

    fun decode(s: String): Map<String, Int> = runCatching { Json.decodeFromString(serializer, s) }.getOrDefault(emptyMap())
}

/** Tap counts for the + grid, on the device only. */
class PlusUsage(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("plus_usage", android.content.Context.MODE_PRIVATE)

    fun counts(): Map<String, Int> = PlusOrder.decode(prefs.getString(KEY, null).orEmpty())

    fun bump(key: String) {
        val now = counts().toMutableMap()
        now[key] = (now[key] ?: 0) + 1
        prefs.edit().putString(KEY, PlusOrder.encode(now)).apply()
    }

    private companion object {
        const val KEY = "counts"
    }
}
