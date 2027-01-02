package dev.clavent.chat

import dev.clavent.memory.LearnTurn
import dev.clavent.memory.LearningTurns
import dev.clavent.memory.MemoryAuto
import dev.clavent.memory.MemoryCandidate
import dev.clavent.memory.decodeSuggestionArg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Post-turn learning of one chat (öğrenen hafıza, extracted from ChatRun): the
 * throttled extraction after a turn and Kaydet/Yoksay on a suggestion notice. The host supplies
 * the memory engine (read fresh: the app wires it after construction), the last user text and
 * the chat items.
 */
internal class ChatLearning(
    private val scope: CoroutineScope,
    private val auto: () -> MemoryAuto?,
    private val sink: Sink,
) {
    /** What the chat shows and holds: items, the last user text, a suggestion notice. */
    interface Sink {
        /** The chat's last user message, the extraction's source text. */
        fun lastUserText(): String?

        fun sourceSession(): String? = null

        /** Shows a learning suggestion under the reply: save or dismiss it (Kaydet/Yoksay). */
        fun showSuggestion(candidate: MemoryCandidate)

        /** The chat's visible items. */
        fun items(): List<ChatItem>

        /** Removes the item [itemKey] (a resolved suggestion notice). */
        fun removeItem(itemKey: String)
    }

    /** What this chat said since its last extraction (at most one run per four qualifying turns). */
    private val turns = LearningTurns()

    /** Post-turn learning extraction, throttled per chat. */
    fun maybeExtract(reply: String) {
        val mem = auto() ?: return
        // The message as the user wrote it: the recalled memories and app lines in front of it are not their words.
        val user = displayPrompt(sink.lastUserText().orEmpty()).removePrefix("/plan ")
        val batch = if (user.startsWith("/")) null else turns.add(LearnTurn(user, reply))
        if (batch != null) {
            val source = dev.clavent.memory.chatMemorySource(sink.sourceSession())
            scope.launch {
                var ok = false
                try {
                    ok = mem.extractTurns(batch, source) { candidate -> sink.showSuggestion(candidate) }
                } finally {
                    turns.finished(batch, ok)
                }
            }
        }
    }

    /**
     * Kaydet/Yoksay on a learning suggestion notice: save it (replacing what it contradicts, or [beside] it when
     * both are true), or drop it and do not offer it again.
     */
    fun resolve(
        noticeKey: String,
        save: Boolean,
        beside: Boolean = false,
    ) {
        val item = sink.items().firstOrNull { it.key == noticeKey } as? ChatItem.Notice
        val candidate = item?.let { decodeSuggestionArg(it.actionArg) }
        if (candidate != null) {
            when {
                !save -> auto()?.dismiss(candidate)
                beside -> auto()?.saveBeside(candidate)
                else -> auto()?.save(candidate)
            }
        }
        sink.removeItem(noticeKey)
    }
}
