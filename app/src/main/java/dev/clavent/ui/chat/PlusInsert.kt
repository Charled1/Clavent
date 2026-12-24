package dev.clavent.ui.chat

/** What the clipboard holds when the "+" sheet's Clipboard box is tapped. */
enum class ClipKind { ATTACH, TEXT, EMPTY }

/** E1: how the "+" sheet fills the draft (spec 2026-11-28-composer-plus-sheet-design). Nothing here sends anything. */
object PlusInsert {
    private const val MAX_QUOTE = 2000
    private val OPEN = Regex("""^\s*[-*]\s*\[ ]\s*(.*?)\s*$""")

    /** [block] after the draft, one blank line between; a blank draft becomes just [block]. */
    fun append(
        draft: String,
        block: String,
    ): String {
        val head = draft.trimEnd()
        return if (head.isEmpty()) block else "$head\n\n$block"
    }

    /** A Markdown quote: the title (if any) first, then [body] cut to [max] characters. */
    fun quote(
        title: String?,
        body: String,
        max: Int = MAX_QUOTE,
    ): String {
        val cut = if (body.length > max) body.take(max) + "…" else body
        val lines = listOfNotNull(title?.trim()?.takeIf { it.isNotEmpty() }) + cut.lines()
        return lines.joinToString("\n") { "> $it" }
    }

    /** The texts of a list's unchecked items. */
    fun openItems(content: String): List<String> =
        content.lines().mapNotNull { OPEN.matchEntire(it)?.groupValues?.get(1) }.filter { it.isNotEmpty() }

    /** The list's open items quoted under its title, or null when nothing is open. */
    fun listBlock(
        title: String,
        content: String,
    ): String? {
        val open = openItems(content)
        if (open.isEmpty()) return null
        return quote(title, open.joinToString("\n") { "- [ ] $it" })
    }

    /** [prefix] (the localized "use the X skill:") at the start of the draft, once. */
    fun withSkill(
        draft: String,
        prefix: String,
    ): String = if (draft.startsWith(prefix)) draft else prefix + draft.trimStart()

    fun clip(
        hasUri: Boolean,
        text: CharSequence?,
    ): ClipKind =
        when {
            hasUri -> ClipKind.ATTACH
            !text.isNullOrBlank() -> ClipKind.TEXT
            else -> ClipKind.EMPTY
        }
}
