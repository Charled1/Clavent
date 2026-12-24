package dev.clavent.ui

/**
 * Incremental [Markdown.blocks] for a streaming reply.
 *
 * Settled blocks (see [Markdown.parse]) are kept as the same instances and only the
 * still-growing tail is parsed again when more text arrives. Text that does not extend
 * the settled prefix (an edit, or a different message reusing this instance) falls back
 * to a full parse, so [update] always returns exactly what [Markdown.blocks] would.
 *
 * Holds mutable state; use from one thread (the composition) only.
 */
class MarkdownStream(
    private val parse: (String) -> MarkdownParse = { Markdown.parse(it) },
) {
    private var lastText = ""
    private var lastBlocks: List<MdBlock> = emptyList()
    private var settledChars = 0
    private var settledBlocks: List<MdBlock> = emptyList()

    fun update(src: String): List<MdBlock> {
        val text = src.replace("\r\n", "\n")
        if (text == lastText) return lastBlocks
        val from =
            if (settledChars > 0 && text.regionMatches(0, lastText, 0, settledChars)) {
                settledChars
            } else {
                0
            }
        val base = if (from > 0) settledBlocks else emptyList()
        val parsed = parse(text.substring(from))
        val blocks = if (base.isEmpty()) parsed.blocks else base + parsed.blocks
        if (parsed.settledChars > 0) {
            settledBlocks = blocks.take(base.size + parsed.settledBlocks)
            settledChars = from + parsed.settledChars
        } else if (from == 0) {
            settledBlocks = emptyList()
            settledChars = 0
        }
        lastText = text
        lastBlocks = blocks
        return blocks
    }
}
