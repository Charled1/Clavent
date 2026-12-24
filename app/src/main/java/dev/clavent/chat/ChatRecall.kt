package dev.clavent.chat

import dev.clavent.memory.MemoryAuto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The memory recall put in front of a chat turn (extracted from ChatSession): the local recall,
 * or the picked embedding provider's ranking when one is wired (ROADMAP 3b-3), with the prefix
 * line and plan wrapping of every message. The host supplies the memory engine (read fresh),
 * the turn prefix and where a wrapped turn goes.
 */
internal class ChatRecall(
    private val scope: CoroutineScope,
    private val auto: () -> MemoryAuto?,
    private val sink: Sink,
) {
    /** The caller's turn settings: the prefix line, plan arming and the open chat's send. */
    interface Sink {
        /** The line put in front of every message ("" by default). */
        fun prefixLine(): String

        /** The plan was entered by this message's wrapping: the armed flag is consumed. */
        fun clearPlanArmed()

        /** Sends [text] (already recalled, prefixed and plan-wrapped) in the open chat. */
        fun send(
            text: String,
            images: List<Pair<String, String>>,
            attachments: List<String>,
            speak: Boolean,
        )
    }

    /** The saved-memories context put in front of [text] ("" when nothing relevant). */
    fun prefix(text: String): String = auto()?.recall(text).orEmpty()

    /** A turn under the local recall (the default path, unchanged). */
    fun deliver(
        text: String,
        armed: Boolean,
        images: List<Pair<String, String>>,
        attachments: List<String>,
        speak: Boolean,
    ) {
        val command = text.trimStart().startsWith("/")
        if (!command && auto()?.hasRemoteRecall() == true) {
            sendWithRemoteRecall(text, images, attachments, speak, armed)
        } else {
            val body = if (command) text else sink.prefixLine() + prefix(text).asContext() + text
            val wrapped = PlanPrompt.wrap(body, armed)
            if (wrapped != body) sink.clearPlanArmed()
            sink.send(wrapped, images, attachments, speak)
        }
    }

    /** A turn whose memory recall was ranked by a picked embedding provider (ROADMAP 3b-3). */
    fun sendWithRemoteRecall(
        text: String,
        images: List<Pair<String, String>>,
        attachments: List<String>,
        speak: Boolean,
        armed: Boolean,
    ) {
        scope.launch {
            val body = sink.prefixLine() + remotePrefix(text).asContext() + text
            val wrapped = PlanPrompt.wrap(body, armed)
            if (wrapped != body) sink.clearPlanArmed()
            sink.send(wrapped, images, attachments, speak)
        }
    }

    /**
     * The remote-ranked recall for [text], or the local one when the ranking fails any way (a
     * cancellation still cancels the turn).
     */
    suspend fun remotePrefix(text: String): String {
        val ranked = runCatching { auto()?.recallAsync(text).orEmpty() }
        val failure = ranked.exceptionOrNull()
        if (failure is CancellationException) throw failure
        return ranked.getOrNull() ?: prefix(text)
    }
}

private fun String.asContext(): String = if (isEmpty()) "" else replace(Regex("\\n+"), "\n") + "\n\n"
