package dev.clavent.ui.chat

import dev.clavent.chat.PlanPrompt
import dev.clavent.chat.displayPrompt

/** One `<untrusted source="…">` block as [dev.clavent.mcp.untrusted] writes it (its body never holds the closing tag). */
private val UNTRUSTED_BLOCK = Regex("""<untrusted source="([^"]*)">\n[\s\S]*?\n</untrusted>""")

/**
 * A user message as the chat bubble shows it: each untrusted block (notification text, screen notes, a Haiku request)
 * becomes a short "📎 label" line. Claude still received the full text; copy and edit use it too.
 */
fun displayText(
    text: String,
    label: (source: String) -> String,
): String = UNTRUSTED_BLOCK.replace(withoutFileNotes(displayPrompt(text).removePrefix(PlanPrompt.ON))) { "📎 " + label(it.groupValues[1]) }
