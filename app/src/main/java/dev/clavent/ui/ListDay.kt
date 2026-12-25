package dev.clavent.ui

import dev.clavent.checklist.ChecklistStore

/** One line of a list as its card shows it. [done] is null for a plain line that is not a check item. */
internal data class ChecklistLine(
    val text: String,
    val done: Boolean?,
)

private val CHECK_ITEM = Regex("""^\s*(?:[-*]\s*)?\[([ xX])]\s*(.+)$""")
private val LINE_MARK = Regex("""^\s*(?:#{1,6}\s+|[-*•]\s+)""")

/** The stored markdown as readable lines: check marks become a state, heading and bullet marks disappear. */
internal fun checklistLines(content: String): List<ChecklistLine> =
    content.lineSequence().mapNotNull { raw ->
        val item = CHECK_ITEM.find(raw)
        when {
            item != null -> ChecklistLine(item.groupValues[2].trim(), done = item.groupValues[1].isNotBlank())
            else -> raw.replace(LINE_MARK, "").trim().takeIf(String::isNotEmpty)?.let { ChecklistLine(it, done = null) }
        }
    }.toList()

/** "How many done / how many check items"; null when the list holds only plain text. */
internal fun checklistProgress(lines: List<ChecklistLine>): Pair<Int, Int>? {
    val items = lines.filter { it.done != null }
    return if (items.isEmpty()) null else items.count { it.done == true } to items.size
}

internal fun listDone(content: String): Boolean = checklistProgress(checklistLines(content))?.let { (done, count) -> done == count } == true

/** Use the visible index, preserving markdown, duplicate names, blank lines and original line endings. */
internal fun toggleLine(
    content: String,
    index: Int,
): String {
    var position = 0
    for (line in Regex("""[^\r\n]+""").findAll(content)) {
        if (checklistLines(line.value).isEmpty()) continue
        if (position++ != index) continue
        val mark = CHECK_ITEM.find(line.value)?.groups?.get(1) ?: return content
        val at = line.range.first + mark.range.first
        return content.replaceRange(at, at + 1, if (mark.value == " ") "x" else " ")
    }
    return content
}

internal fun appendItem(
    content: String,
    input: String,
): String? {
    val value = input.trim().replace(Regex("""[\r\n]+"""), " ")
    if (value.isEmpty()) return null
    return (content.trimEnd() + "\n- [ ] " + value).trim().takeIf { it.length <= ChecklistStore.MAX_CONTENT }
}
