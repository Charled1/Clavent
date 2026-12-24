package dev.clavent.assistant

import java.time.LocalDate

/**
 * Suggestions the user closed today. Stored as "yyyy-MM-dd|id"; a dismissal lasts until the day ends, and older
 * entries are dropped whenever the set is saved.
 */
class DismissStore(
    private val load: () -> Set<String>,
    private val save: (Set<String>) -> Unit,
    private val today: () -> LocalDate,
) {
    @Synchronized
    fun dismiss(id: String) {
        val prefix = "${today()}|"
        save(load().filter { it.startsWith(prefix) }.toSet() + (prefix + id))
    }

    @Synchronized
    fun isDismissed(id: String): Boolean = "${today()}|$id" in load()

    /** The ids recorded today. */
    @Synchronized
    fun todayIds(): Set<String> {
        val prefix = "${today()}|"
        return load().filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
    }
}
