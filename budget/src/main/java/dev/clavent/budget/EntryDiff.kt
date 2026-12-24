package dev.clavent.budget

/** What a month change did to its records, by store id: the Room store writes only these rows (ADR-0034). */
object EntryDiff {
    data class Result(val inserted: List<Entry>, val updated: List<Entry>, val deletedIds: List<Long>)

    fun diff(
        before: List<Entry>,
        after: List<Entry>,
    ): Result {
        val old = before.filter { it.id != 0L }.associateBy { it.id }
        val keptIds = after.mapNotNull { e -> e.id.takeIf { it != 0L } }.toSet()
        return Result(
            inserted = after.filter { it.id == 0L || it.id !in old },
            updated = after.filter { it.id != 0L && old[it.id] != null && old[it.id] != it },
            deletedIds = old.keys.filter { it !in keptIds },
        )
    }
}
