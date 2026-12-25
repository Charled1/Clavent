package dev.clavent.policy

/** Reads a shell command line for [Hardline]: what in it is only noise around the commands. */
internal object ShellText {
    private const val WORD_ENDS = " \t\n;&|()<>"
    private val SHELLS = setOf("sh", "bash", "su")
    private val SHELL_LONG_WITH_VALUE = setOf("--rcfile", "--init-file")
    private val OPTIONS_END = setOf("-", "--")

    /** `su` options with a value of their own: shell, groups, context, target. */
    private const val SU_WITH_VALUE = "sgGZzt"

    /** What follows a separate `-c` word, wherever it stands on the line. */
    fun afterBareC(line: List<String>): String? = rest(line, line.indexOf("-c").takeIf { it > 0 }?.plus(1))

    /**
     * The command string of `sh`/`bash` when a `c` is among its options, alone or combined: `-ec`, `-ce`,
     * `-o pipefail -ec`, `-c -e`. Options after the script's own name belong to the script and are not read.
     */
    fun shellCommand(line: List<String>): String? {
        var takesCommand = false
        var i = 1
        while (i < line.size && line[i].first() in "-+" && line[i] !in OPTIONS_END) {
            val word = line[i]
            if (isShort(word) && 'c' in word) takesCommand = true
            // `-o name`, also combined as in `-eo pipefail`.
            val hasValue = if (word.startsWith("--")) word in SHELL_LONG_WITH_VALUE else word.last() in "oO"
            i += if (hasValue) 2 else 1
        }
        if (line.getOrNull(i) in OPTIONS_END) i++
        return rest(line, i.takeIf { takesCommand })
    }

    /**
     * What `su` starts, as words: the string of `-c`, `-lc` or `--command`, or a shell named after the user
     * (`su 0 sh -ec …`). Null when it is neither.
     */
    fun suCommand(line: List<String>): List<String>? {
        var operands = 0
        var i = 1
        var found: List<String>? = null
        while (i < line.size && operands < 2 && found == null) {
            val word = line[i]
            if (!word.startsWith("-")) operands++
            val attached = suAttached(word)
            if (attached != null) {
                val text = (listOf(attached) + line.drop(i + 1)).filter { it.isNotEmpty() }.joinToString(" ")
                found = listOf("sh", "-c", text)
            } else if (operands == 2 && word.substringAfterLast('/') in SHELLS) {
                found = line.drop(i)
            }
            i += if (isShort(word) && word.last() in SU_WITH_VALUE) 2 else 1
        }
        return found
    }

    /** The text glued to a `su` option that takes the command ("" when it is the next word), else null. */
    private fun suAttached(word: String): String? =
        when {
            word.startsWith("--command=") -> word.substringAfter('=')
            word == "--command" -> ""
            isShort(word) && 'c' in word -> word.substringAfter('c')
            else -> null
        }

    /** One dash and letters: `-e`, `-ec`. */
    private fun isShort(word: String): Boolean = word.length > 1 && word[0] == '-' && word[1] != '-'

    private fun rest(
        line: List<String>,
        from: Int?,
    ): String? = from?.takeIf { it < line.size }?.let { line.drop(it).joinToString(" ") }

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
