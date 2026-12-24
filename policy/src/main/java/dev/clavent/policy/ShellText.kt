package dev.clavent.policy

/** Reads a shell command line for [Hardline]: what in it is only noise around the commands. */
internal object ShellText {
    private const val WORD_ENDS = " \t\n;&|()<>"

    /**
     * [command] without comments, redirections and line continuations. An apostrophe in a comment or a leading
     * redirection (`>x reboot`) otherwise hides the program behind it from the word checks.
     */
    fun plain(command: String): String {
        val text = command.replace("\\\n", "")
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val end =
                when {
                    c == '#' && startsWord(text, i, out) -> text.indexOf('\n', i).takeIf { it >= 0 } ?: text.length
                    (c == '<' || c == '>') && !text.startsWith("<<", i) -> afterRedirection(text, i)
                    else -> -1
                }
            if (end < 0) {
                val next = if (text.startsWith("<<", i)) i + 2 else afterPiece(text, i)
                out.append(text, i, next)
                i = next
            } else {
                if (c != '#') dropDescriptor(out)
                i = end
            }
        }
        return out.toString()
    }

    /** The end of the quoted text, escape or single character at [i]. */
    private fun afterPiece(
        text: String,
        i: Int,
    ): Int {
        var end = i + 1
        when (text[i]) {
            '\\' -> end++
            '\'' -> end = text.indexOf('\'', end) + 1
            '"' -> {
                while (end < text.length && text[end] != '"') end += if (text[end] == '\\') 2 else 1
                end++
            }
        }
        return if (end <= i) text.length else end.coerceAtMost(text.length)
    }

    private fun afterRedirection(
        text: String,
        i: Int,
    ): Int {
        var end = i + 1
        while (end < text.length && text[end] in "<>&|") end++
        while (end < text.length && text[end] in " \t") end++
        while (end < text.length && text[end] !in WORD_ENDS) end = afterPiece(text, end)
        return end
    }

    /** `2>file`: the number in front belongs to the redirection. */
    private fun dropDescriptor(out: StringBuilder) {
        val digits = out.length - out.takeLastWhile(Char::isDigit).length
        if (digits == 0 || out[digits - 1] in WORD_ENDS) out.setLength(digits)
        out.append(' ')
    }

    /** True when a new word begins at [i]: a word end stands before it that no backslash made part of a word. */
    private fun startsWord(
        text: String,
        i: Int,
        out: CharSequence,
    ): Boolean {
        val escapes = text.substring(0, (i - 1).coerceAtLeast(0)).takeLastWhile { it == '\\' }.length
        return out.isEmpty() || out.last() in WORD_ENDS && escapes % 2 == 0
    }
}
