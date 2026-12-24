package dev.clavent.checklist

data class ChecklistDiff(
    val added: List<String>,
    val removed: List<String>,
)

/** Small line diff for checklist history: enough to show what changed without a new dependency. */
object ChecklistDiffer {
    fun diff(
        old: String,
        new: String,
    ): ChecklistDiff {
        val before = old.lines().filter { it.isNotBlank() }
        val after = new.lines().filter { it.isNotBlank() }
        val beforeCounts = before.groupingBy { it }.eachCount().toMutableMap()
        val afterCounts = after.groupingBy { it }.eachCount().toMutableMap()
        val added = mutableListOf<String>()
        val removed = mutableListOf<String>()
        after.forEach { line ->
            val left = beforeCounts[line] ?: 0
            if (left > 0) beforeCounts[line] = left - 1 else added += line
        }
        before.forEach { line ->
            val left = afterCounts[line] ?: 0
            if (left > 0) afterCounts[line] = left - 1 else removed += line
        }
        return ChecklistDiff(added, removed)
    }
}
