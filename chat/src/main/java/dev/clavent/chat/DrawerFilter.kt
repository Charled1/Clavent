package dev.clavent.chat

import dev.clavent.assistant.SuggestionRules

/**
 * Drawer search: matches the title the user sees, so an automatic entry (empty title, shown as [systemLabel]) is found
 * by that label. Case and Turkish diacritics are ignored.
 */
fun matchesQuery(
    e: ChatHistory.Entry,
    query: String,
    systemLabel: String,
): Boolean {
    val q = SuggestionRules.fold(query.trim())
    return q.isEmpty() || SuggestionRules.fold(if (e.system) systemLabel else e.title).contains(q)
}

/** A drawer line: a chat, or the header of a task's folded runs. */
sealed interface DrawerRow {
    data class Chat(
        val entry: ChatHistory.Entry,
        val inGroup: Boolean = false,
    ) : DrawerRow

    data class Group(
        val key: String,
        val title: String,
        val count: Int,
        val modified: Long,
        val expanded: Boolean,
    ) : DrawerRow
}

/**
 * Folds the runs of one automation task into one row (user 2026-11-29: Vadeli scans piled up), placed where its newest
 * run was. Pinned chats and a task with a single run stay plain rows. Runs from before the task mark group by a current
 * task's name ([taskNames]). [expanded] holds the open groups' keys.
 */
fun drawerRows(
    entries: List<ChatHistory.Entry>,
    expanded: Set<String>,
    taskNames: Set<String> = emptySet(),
): List<DrawerRow> {
    fun key(e: ChatHistory.Entry): String? =
        when {
            e.pinned -> null
            e.task != null -> "task:${e.task}"
            !e.system && e.title in taskNames -> "name:${e.title}"
            else -> null
        }
    val members = entries.groupBy(::key).filterKeys { it != null }.filterValues { it.size > 1 }
    val placed = mutableSetOf<String>()
    return buildList {
        for (e in entries) {
            val k = key(e)
            val group = k?.let(members::get)
            if (group == null) {
                add(DrawerRow.Chat(e))
            } else if (placed.add(k)) {
                val open = k in expanded
                add(DrawerRow.Group(k, group.first().title, group.size, group.maxOf { it.modified }, open))
                if (open) group.forEach { add(DrawerRow.Chat(it, inGroup = true)) }
            }
        }
    }
}

/** Every chat in one place of the drawer: under its project, or among the others. */
data class DrawerShelves(
    /** By slug, newest first; a project keeps its idle chats too. */
    val inProjects: Map<String, List<ChatHistory.Entry>>,
    val loose: List<ChatHistory.Entry>,
    val looseArchived: List<ChatHistory.Entry>,
    private val archivedIds: Set<String>,
) {
    fun isArchived(e: ChatHistory.Entry): Boolean = e.id in archivedIds
}

/** [projects]: the slugs there are, null while they are still being read. A chat of a project that is gone is loose. */
fun shelve(
    entries: List<ChatHistory.Entry>,
    archived: List<ChatHistory.Entry>,
    projects: Set<String>?,
): DrawerShelves {
    fun held(e: ChatHistory.Entry) = e.project != null && (projects == null || e.project in projects)
    return DrawerShelves(
        inProjects = (entries + archived).filter(::held).groupBy { it.project.orEmpty() },
        loose = entries.filterNot(::held),
        looseArchived = archived.filterNot(::held),
        archivedIds = archived.map { it.id }.toSet(),
    )
}
