package dev.clavent.chat

import dev.clavent.diag.DiagLog

/** ADR-0071: one new chat turn exactly as `send` built it; forwarded unchanged to the dsh turn. */
internal data class ChatTurnArgs(
    val message: String,
    val images: List<Pair<String, String>>,
    val text: String,
    val previousReply: String?,
    val route: dev.clavent.engine.DshRoute,
    val midTask: Boolean,
)

/**
 * The offline fallback of a new chat turn (ADR-0071, extracted from ChatSession.ChatRun): a plain
 * text turn goes to the on-device model only when it answered offline; otherwise the dsh turn runs
 * exactly as before (cloud route and backups, park notice when offline). The host supplies the
 * runner (read fresh: the setting applies at once) and the turn's own finishing.
 */
internal class ChatOfflineTurn(
    private val sink: Sink,
    private val runner: () -> OfflineFallbackRunner?,
) {
    /** What the chat does with an offline answer: show it, speak it, end the turn. */
    interface Sink {
        /** Whether [myTurn] is still the chat's current turn (a stopped or superseded one is not). */
        fun isTurnCurrent(myTurn: Long): Boolean

        /** Shows [text] as the chat's assistant reply. */
        fun addAssistantReply(text: String)

        /** Announces [text] as a finished turn's reply. */
        fun emitReply(text: String)

        /** The turn asked to be spoken and speaking is on. */
        fun shouldSpeak(): Boolean

        /** Speaks [text] aloud. */
        fun speakReply(text: String)

        /** The speak-me-next flag is consumed by this answer, spoken or not. */
        fun clearSpeakNext()

        /** Finishes the turn's trace. */
        fun finishTrace()

        /** Ends turn [myTurn]'s busy state. */
        fun endTurnBusy(myTurn: Long)

        /** Sends [args] on the dsh turn, unchanged. */
        fun sendDshTurn(args: ChatTurnArgs)
    }

    /**
     * ADR-0071: a new chat turn goes to Nano only when it answered offline; otherwise the dsh
     * turn runs exactly as before (cloud route and backups, park notice when offline).
     */
    suspend fun sendChatTurn(
        args: ChatTurnArgs,
        myTurn: Long,
    ) {
        if (offlineAnswer(args, myTurn)) return
        sink.sendDshTurn(args)
    }

    /** ADR-0071: the on-device answer for this turn when the fallback fires; true = turn handled. */
    suspend fun offlineAnswer(
        args: ChatTurnArgs,
        myTurn: Long,
    ): Boolean {
        val plain = args.images.isEmpty() && !args.message.trimStart().startsWith("/")
        val reply =
            if (plain) {
                runner()?.tryAnswer(args.message, isTaskTurn = false)
            } else {
                null
            }
        val answered = reply != null && sink.isTurnCurrent(myTurn)
        if (answered && reply != null) {
            DiagLog.log(TAG, "offline fallback answered a chat turn")
            sink.addAssistantReply(reply)
            sink.emitReply(reply)
            if (sink.shouldSpeak()) sink.speakReply(reply)
            sink.clearSpeakNext()
            sink.finishTrace()
            sink.endTurnBusy(myTurn)
        }
        return answered || reply != null
    }

    private companion object {
        const val TAG = "chat"
    }
}
