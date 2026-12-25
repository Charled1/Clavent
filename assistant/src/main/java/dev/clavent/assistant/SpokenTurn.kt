package dev.clavent.assistant

import dev.clavent.chat.ChatItem
import java.util.Locale

/**
 * What to say next of a running turn. Text is taken from the raw reply by offset, so every sentence is handed out once
 * even though the model is still writing. A lone short sentence may turn out to be a status line (a tool follows), so
 * unless every line is narrated a line counts as the reply only from its second sentence on, or when the turn ends.
 */
class SpokenTurn {
    private val offsets = HashMap<String, Int>()
    private val spokenChars = HashMap<String, Int>()

    fun reset() {
        offsets.clear()
        spokenChars.clear()
    }

    fun next(
        items: List<ChatItem>,
        sinceKey: String?,
        level: Narration,
        finished: Boolean,
    ): List<String> {
        val start = items.indexOfFirst { it.key == sinceKey }
        if (start < 0) return emptyList()
        val lines = items.drop(start + 1).filterIsInstance<ChatItem.Assistant>().filter { it.text.isNotBlank() }
        return lines.flatMapIndexed { i, line ->
            val last = i == lines.lastIndex
            when {
                finished && last -> take(line, line.text.length)
                last && items.last().key == line.key && !line.interim -> stream(line, level)
                else -> settle(line, level)
            }
        }
    }

    private fun stream(
        line: ChatItem.Assistant,
        level: Narration,
    ): List<String> {
        val from = offsets[line.key] ?: 0
        val ends = ends(line.text, from)
        val result = level == Narration.SHORT && line.text.trimStart().startsWith(MARK)
        val isReply = from > 0 || level == Narration.EVERY || result || ends.size >= 2
        if (ends.isEmpty()) return emptyList()
        // A lone status followed by whitespace or a partial token is still ambiguous.
        // Start reading once two words of the next sentence have arrived.
        if (!isReply && !CONTINUATION.containsMatchIn(line.text.substring(ends.last()))) return emptyList()
        return take(line, ends.last())
    }

    /** A tool followed: the line was a status. Already started aloud = finish it; else the narration level decides. */
    private fun settle(
        line: ChatItem.Assistant,
        level: Narration,
    ): List<String> {
        val status = Status(line.key, line.text, line.text.trimStart().startsWith(MARK))
        if ((offsets[line.key] ?: 0) > 0 || VoiceNarration.speaks(level, status)) return take(line, line.text.length)
        offsets[line.key] = line.text.length
        return emptyList()
    }

    private fun take(
        line: ChatItem.Assistant,
        to: Int,
    ): List<String> {
        val from = (offsets[line.key] ?: 0).coerceAtMost(line.text.length)
        if (to <= from) return emptyList()
        offsets[line.key] = to
        val out = ArrayList<String>()
        var at = from
        for (end in ends(line.text.substring(0, to), from) + to) {
            var piece = line.text.substring(at, end).replace(CODE, " ").trim()
            if (at == 0) piece = piece.removePrefix(MARK).trim()
            at = end
            val used = spokenChars[line.key] ?: 0
            if (piece.none { it.isLetterOrDigit() } || used >= MAX_CHARS) continue
            val clean = piece.replace(SPACES, " ").take(MAX_CHARS - used)
            spokenChars[line.key] = used + clean.length
            out += clean
        }
        return out
    }

    /** Offsets after each complete sentence; a sentence is complete once whitespace follows its end mark. */
    private fun ends(
        text: String,
        from: Int,
    ): List<Int> {
        val ends = ArrayList<Int>()
        var code = false
        var sentence = from
        var i = from
        while (i < text.length) {
            if (text.startsWith(FENCE, i)) {
                code = !code
                i += FENCE.length
                continue
            }
            val c = text[i]
            val stop = c == '\n' || (c in ".!?…" && text.getOrNull(i + 1)?.isWhitespace() == true && !(c == '.' && joins(text, sentence, i)))
            if (!code && stop) {
                if (text.substring(sentence, i).any { it.isLetterOrDigit() }) ends += i + 1
                sentence = i + 1
            }
            i++
        }
        return ends
    }

    /** "15. gün" and "Dr. Ayşe": the dot belongs to the word, not to the sentence. */
    private fun joins(
        text: String,
        sentence: Int,
        dot: Int,
    ): Boolean {
        val word = text.substring(sentence, dot).takeLastWhile { !it.isWhitespace() }
        return word.lastOrNull()?.isDigit() == true || word.lowercase(Locale.ROOT) in SHORT_FORMS
    }

    companion object {
        /** One reply is read up to here; the rest is on the screen. */
        const val MAX_CHARS = 1_200
        private const val FENCE = "```"
        private val MARK = VoiceNarration.RESULT_MARK.trim()
        private val CODE = Regex("```[\\s\\S]*?(```|$)")
        private val SPACES = Regex("\\s+")
        private val CONTINUATION = Regex("""^\s*[\p{L}\p{N}]+\s+[\p{L}\p{N}]+(?:\s|[,.!?…])""")
        private val SHORT_FORMS = setOf("dr", "prof", "doç", "av", "örn", "bkz", "no", "sn", "st", "mr", "mrs", "ms")
    }
}

/** Sentences waiting to be said. [interrupt] keeps the cut one, so a cough does not cost the user the answer. */
class SpeechQueue {
    private val waiting = ArrayDeque<String>()
    private var current: String? = null
    var interrupted = false
        private set

    val isEmpty: Boolean get() = waiting.isEmpty()

    fun add(lines: List<String>) {
        waiting.addAll(lines)
    }

    /** The next breath: the first waiting sentence plus the ones that still fit, so short sentences do not stutter. */
    fun next(): String? {
        if (interrupted) return null
        val breath = StringBuilder(waiting.removeFirstOrNull() ?: return null.also { current = null })
        while (waiting.isNotEmpty() && breath.length + 1 + waiting.first().length <= BREATH_CHARS) {
            breath.append(' ').append(waiting.removeFirst())
        }
        return breath.toString().also { current = it }
    }

    fun interrupt() {
        interrupted = true
    }

    fun resume() {
        interrupted = false
        current?.let { waiting.addFirst(it) }
        current = null
    }

    fun clear() {
        waiting.clear()
        current = null
        interrupted = false
    }

    companion object {
        const val BREATH_CHARS = 240
    }
}
