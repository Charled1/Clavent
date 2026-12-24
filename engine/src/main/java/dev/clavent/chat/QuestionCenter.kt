package dev.clavent.chat

import dev.clavent.engine.QuestionAnswer
import dev.clavent.engine.QuestionRequest
import dev.clavent.engine.UserQuestion
import dev.clavent.engine.UserQuestions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * The agent's `ask_user_question` calls waiting in the chat. dsh times the call itself (and sends
 * `user-question.cancelled`), so nothing here times out; a turn that is stopped cancels the wait.
 */
class QuestionCenter {
    data class Pending(val request: QuestionRequest, val reply: CompletableDeferred<List<QuestionAnswer>>)

    private val _pending = MutableStateFlow<List<Pending>>(emptyList())
    val pending: StateFlow<List<Pending>> = _pending

    suspend fun ask(request: QuestionRequest): List<QuestionAnswer> {
        val p = Pending(request, CompletableDeferred())
        _pending.update { it + p }
        return try {
            p.reply.await()
        } finally {
            _pending.update { list -> list.filterNot { it === p } }
        }
    }

    fun answer(
        requestId: String,
        answers: List<QuestionAnswer>,
    ) {
        find(requestId)?.reply?.complete(answers)
    }

    fun skip(requestId: String) {
        find(requestId)?.let { it.reply.complete(UserQuestions.skipped(it.request.questions)) }
    }

    /** The engine gave up on the question (timeout, turn stopped): the card goes away. */
    fun cancel(requestId: String) = skip(requestId)

    private fun find(requestId: String) = _pending.value.firstOrNull { it.request.requestId == requestId }

    companion object {
        fun answerFor(
            question: UserQuestion,
            selected: Set<String>,
            typed: String,
        ): QuestionAnswer =
            QuestionAnswer(
                question.id,
                question.options.map { it.label }.filter { it in selected },
                typed.trim().ifEmpty { null },
            )
    }
}
