package dev.clavent.assistant

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.LocalDate

enum class LearnEvent { SHOWN, USED, DISMISSED }

/**
 * Suggestions learn from the user, on the device: a card type dismissed three times within a week and not used since
 * rests for seven days after the last dismissal. Bills and missed calls never rest (they are often closed after being
 * handled elsewhere). Events are kept for 14 days as a small JSON list.
 */
object SuggestionLearning {
    @Serializable private data class Event(val t: String, val e: LearnEvent, val d: String, val hour: Int? = null)

    private const val KEEP_DAYS = 14L
    private const val WINDOW_DAYS = 7L
    private const val REST_DAYS = 7L
    private const val DISMISSALS = 3
    private val LIST = ListSerializer(Event.serializer())

    /** The learned type of a card; null for kinds that are never learned. */
    fun typeOf(s: Suggestion): String? =
        when (s) {
            is Suggestion.Claude -> "claude"
            is Suggestion.Rule -> if (s.kind == SuggestionKind.BILL || s.kind == SuggestionKind.MISSED_CALL) null else s.kind.name
        }

    /** [json] with one more event; SHOWN at most once per type and day; events older than 14 days dropped. */
    fun record(
        json: String?,
        type: String,
        ev: LearnEvent,
        today: LocalDate,
        hour: Int? = null,
    ): String {
        val day = today.toString()
        val kept = load(json).filter { runCatching { !LocalDate.parse(it.d).isBefore(today.minusDays(KEEP_DAYS)) }.getOrDefault(false) }
        val dup = ev == LearnEvent.SHOWN && kept.any { it.t == type && it.e == ev && it.d == day }
        return Json.encodeToString(LIST, if (dup) kept else kept + Event(type, ev, day, hour))
    }

    /** Three dismissals at the same hour defer that type only until the next refresh outside that hour. */
    fun restingAt(
        json: String?,
        today: LocalDate,
        hour: Int,
    ): Set<String> =
        load(json).groupBy { it.t }.filterValues { events ->
            if (!rests(events, today)) return@filterValues false
            val recent =
                events.drop(events.indexOfLast { it.e == LearnEvent.USED } + 1)
                    .filter { it.e == LearnEvent.DISMISSED && it.d >= today.minusDays(WINDOW_DAYS).toString() }
                    .takeLast(DISMISSALS)
            val sameHour = recent.map { it.hour }.distinct().singleOrNull()
            sameHour == null || hour == sameHour
        }.keys

    /** Types resting today. */
    fun suppressed(
        json: String?,
        today: LocalDate,
    ): Set<String> = load(json).groupBy { it.t }.filter { (_, events) -> rests(events, today) }.keys

    /** How many [ev] events of [type] are kept (for tests and diagnostics). */
    fun count(
        json: String?,
        type: String,
        ev: LearnEvent,
    ): Int = load(json).count { it.t == type && it.e == ev }

    private fun rests(
        events: List<Event>,
        today: LocalDate,
    ): Boolean {
        val dated = events.mapNotNull { e -> runCatching { LocalDate.parse(e.d) }.getOrNull()?.let { e.e to it } }
        // A use wipes the slate: only dismissals after the latest use count.
        val lastUse = dated.filter { it.first == LearnEvent.USED }.maxOfOrNull { it.second }
        val dismissed =
            dated.filter { it.first == LearnEvent.DISMISSED && (lastUse == null || it.second.isAfter(lastUse)) }.map { it.second }
        val last = dismissed.maxOrNull() ?: return false
        if (!today.isBefore(last.plusDays(REST_DAYS))) return false
        return dismissed.count { !it.isBefore(last.minusDays(WINDOW_DAYS - 1)) } >= DISMISSALS
    }

    private fun load(json: String?): List<Event> = if (json.isNullOrBlank()) emptyList() else runCatching { Json.decodeFromString(LIST, json) }.getOrDefault(emptyList())
}
