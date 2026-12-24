package dev.clavent.capture

import dev.clavent.memory.R
import dev.clavent.memory.MemoryRejection

/** D.15: how a selected text is filed (spec 2026-11-28-capture-search-design §1). */
object Capture {
    /** A leading bullet, number or checkbox the text already has; it is replaced, never doubled. */
    private val LEAD = Regex("""^\s*(?:[-*•·]\s*|\d+[.)]\s*)?(?:\[[ xX]]\s*)?""")

    /** Every non-blank line as an unchecked item (`- [ ] text`). */
    fun toChecklistLines(text: String): List<String> =
        text.lines().map { it.replace(LEAD, "").trim() }.filter { it.isNotEmpty() }.map { "- [ ] $it" }

    /** A new list's name: its first item's text (no checkbox), at most 40 characters. */
    fun newListTitle(lines: List<String>): String = lines.firstOrNull()?.removePrefix("- [ ] ")?.trim()?.take(40).orEmpty()

    /** [lines] after the list's current content (trailing blank lines dropped). */
    fun appendToList(
        content: String,
        lines: List<String>,
    ): String {
        val head = content.trimEnd('\n', '\r', ' ')
        val tail = lines.joinToString("\n")
        return if (head.isEmpty()) tail else "$head\n$tail"
    }

    /** What to tell the user when the memory store refused the text. */
    fun memoryProblem(r: MemoryRejection): Int =
        when (r) {
            MemoryRejection.EMPTY -> R.string.capture_err_empty
            MemoryRejection.TOO_LONG -> R.string.capture_err_long
            MemoryRejection.SECRET_LIKE -> R.string.capture_err_secret
            MemoryRejection.ITEM_LIMIT, MemoryRejection.TOTAL_LIMIT -> R.string.capture_err_full
            MemoryRejection.UNKNOWN_ID, MemoryRejection.STALE_WRITE, MemoryRejection.UNREADABLE -> R.string.capture_err_unreadable
        }
}
