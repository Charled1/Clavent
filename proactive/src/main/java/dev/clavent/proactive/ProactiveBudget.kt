package dev.clavent.proactive

import dev.clavent.decision.Answer
import dev.clavent.decision.Question
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

/** Proactive's decision-model requests on [day] (ISO local date); null day = none yet. */
data class RequestDay(
    val day: String?,
    val count: Int,
)

/** E6: Proactive's daily cap on decision-model requests; over it the gate falls back to on-device rules. */
object ProactiveBudget {
    const val DEFAULT_DAILY = 100
    val RANGE = 25..500

    /** The usage after one more request on [today], or null when [limit] is already reached. A new day starts at zero. */
    fun take(
        u: RequestDay,
        today: LocalDate,
        limit: Int,
    ): RequestDay? {
        val used = used(u, today)
        return if (used >= limit) null else RequestDay(today.toString(), used + 1)
    }

    fun used(
        u: RequestDay,
        today: LocalDate,
    ): Int = if (u.day == today.toString()) u.count else 0

    /** [ask] behind the cap: [take] is asked first and a refusal answers null (the gate's "no answer" path). */
    fun guard(
        take: () -> Boolean,
        ask: suspend (String?, JsonObject, List<Question>) -> Map<String, Answer>?,
    ): suspend (String?, JsonObject, List<Question>) -> Map<String, Answer>? =
        { pkg, state, questions -> if (take()) ask(pkg, state, questions) else null }
}
