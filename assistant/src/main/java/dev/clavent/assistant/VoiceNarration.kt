package dev.clavent.assistant

import dev.clavent.chat.ChatItem
import java.util.Locale

// Narration lives in :settings (dev.clavent.assistant package, G2/A1); same package, no import needed.

/** One status line of the running turn; [result] = a step that produced something (sent, added, a reply came). */
data class Status(
    val key: String,
    val text: String,
    val result: Boolean,
)

object VoiceNarration {
    /** The model starts a result step's status line with this; it is not shown or spoken. */
    const val RESULT_MARK = "✓ "

    private val STOP = setOf("dur", "durdur", "iptal", "vazgeç", "stop")

    /** The turn's interim assistant lines after [sinceKey]; once [finished], the last one is the reply, not a status. */
    fun statuses(
        items: List<ChatItem>,
        sinceKey: String?,
        finished: Boolean,
    ): List<Status> {
        val lines = turn(items, sinceKey).filterIsInstance<ChatItem.Assistant>().filter { it.text.isNotBlank() }
        val interim = if (finished) lines.dropLast(1) else lines
        return interim.map { a ->
            val t = a.text.trim()
            val result = t.startsWith(RESULT_MARK.trim())
            Status(a.key, if (result) t.removePrefix(RESULT_MARK.trim()).trim() else t, result)
        }
    }

    /** The finished turn's reply: its last assistant line, without the result mark. */
    fun reply(
        items: List<ChatItem>,
        sinceKey: String?,
    ): String? =
        turn(items, sinceKey).filterIsInstance<ChatItem.Assistant>().lastOrNull { it.text.isNotBlank() }
            ?.text?.trim()?.removePrefix(RESULT_MARK.trim())?.trim()

    /** The error a turn ended with when nothing was answered after it, or null. */
    fun failure(
        items: List<ChatItem>,
        sinceKey: String?,
    ): String? =
        (turn(items, sinceKey).lastOrNull { it is ChatItem.Assistant || (it is ChatItem.Notice && it.isError) } as? ChatItem.Notice)
            ?.text?.trim()?.takeIf { it.isNotEmpty() }

    fun speaks(
        level: Narration,
        status: Status,
    ): Boolean =
        when (level) {
            Narration.EVERY -> true
            Narration.SHORT -> status.result
            Narration.RESULT -> false
        }

    /** A take that is only a stop word ends the job instead of being sent. */
    fun isStop(heard: String): Boolean = heard.lowercase(Locale("tr")).replace(Regex("[^\\p{L}\\s]"), "").trim() in STOP

    /** What a voice-mode message carries for the model: short spoken status lines while it works. */
    fun prefix(text: String): String =
        "$text${dev.clavent.chat.VOICE_MODE_MARK} the user only listens. Write plain spoken words: no Markdown, lists, links or code. " +
            "When no step is needed, answer at once in one to three short sentences. After each step write one short status line in the user's language on its own; " +
            "start it with \"${RESULT_MARK.trim()}\" when the step produced something (a message sent, an item added, a reply " +
            "received). End with one short spoken sentence that says the result.)"

    /**
     * The same for live use, where waiting is what hurts: known steps go in one series, and fewer lines are written.
     * [others]: what else the recogniser may have heard, so the model can tell what was really said.
     */
    fun livePrefix(
        text: String,
        others: List<String> = emptyList(),
    ): String =
        "$text${dev.clavent.chat.VOICE_MODE_MARK} live use; the user speaks and listens while you work, and wants it fast. " +
            "The words come from speech recognition and may be misheard: read them by sound, with the open app and the talk so far in mind. " +
            (if (others.isEmpty()) "" else "It may also have been: ${others.take(MAX_OTHERS).joinToString(" / ") { "\"${it.take(OTHER_CHARS)}\"" }}. ") +
            "When the meaning is still unclear, ask one short question instead of guessing; never guess at an amount, an address or a recipient. " +
            "Do every step you already know in one screen_do series instead of one call per step, and look again only when you must. " +
            "Write plain spoken words: no Markdown, lists, links or code. When no step is needed, answer at once in one or two short sentences. " +
            "Write a status line only when something was produced (sent, added, found); start it with \"${RESULT_MARK.trim()}\". " +
            "End with one short spoken sentence in the user's language that says the result.)"

    private const val MAX_OTHERS = 4
    private const val OTHER_CHARS = 160

    private fun turn(
        items: List<ChatItem>,
        sinceKey: String?,
    ): List<ChatItem> {
        val i = items.indexOfFirst { it.key == sinceKey }
        return if (i < 0) emptyList() else items.drop(i + 1)
    }
}
