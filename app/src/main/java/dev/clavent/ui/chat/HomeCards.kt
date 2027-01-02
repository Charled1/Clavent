package dev.clavent.ui.chat

/**
 * The areas under the day on the home page. The user turns them on or off under "Düzenle"; the order is fixed (user
 * ruling), at most [MAX] of them.
 */
object HomeCards {
    val ALL =
        listOf(
            "budget", "futures", "health", "sports", "goals", "tasks", "lists", "memory", "invest",
            "calendar", "notifications", "miniapps", "opportunity", "social",
        )
    val DEFAULT = ALL.take(9).toSet() + setOf("miniapps")
    const val MAX = 12

    private val MOVED = mapOf("today" to "goals", "apps" to "miniapps")

    /** Where the choice is kept, in the settings preferences. */
    const val KEY = "homeCards"

    fun visible(on: Set<String>): List<String> = ALL.filter { it in on }

    fun toggle(
        on: Set<String>,
        key: String,
    ): Set<String> =
        when {
            key in on -> on - key
            key !in ALL || on.size >= MAX -> on
            else -> on + key
        }

    fun encode(on: Set<String>): String = visible(on).joinToString(",")

    /**
     * Null = never saved (the default); an empty string is a choice of no areas. A choice saved while Bugün was its
     * own page had no Hedefler to choose: Bugün's place goes to it. "Uygulamalar" and the mini apps are one page now.
     */
    fun decode(s: String?): Set<String> = s?.split(',')?.map { MOVED[it] ?: it }?.filter { it in ALL }?.distinct()?.take(MAX)?.toSet() ?: DEFAULT
}
