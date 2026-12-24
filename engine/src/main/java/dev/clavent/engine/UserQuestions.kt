package dev.clavent.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** One choice of an `ask_user_question` question. */
data class QuestionOption(val label: String, val description: String?)

/** One question of dsh's `user-question/ask` (dsh-tool-ask-user; `multi_select` arrives as `multiSelect`). */
data class UserQuestion(
    val id: String,
    val question: String,
    val header: String?,
    val options: List<QuestionOption>,
    val multiSelect: Boolean,
    /** E13: longer text under the question (the plan of a plan review). */
    val detail: String? = null,
    /** E13: what the question is for (intent.kind, e.g. plan-review); null for ordinary questions. */
    val kind: String? = null,
    /** E13: the option that approves (intent.approve). */
    val approve: String? = null,
)

/** A `user-question/ask` request: [sessionId] is the asking conversation. */
data class QuestionRequest(val requestId: String, val sessionId: String, val questions: List<UserQuestion>)

/** The user's answer to one question: chosen option labels and optional typed text. Empty + no text = skipped. */
data class QuestionAnswer(val id: String, val selected: List<String>, val custom: String?)

object UserQuestions {
    fun parse(p: JsonObject): QuestionRequest? {
        val requestId = p.str("requestId") ?: return null
        val sessionId = p.str("sessionId") ?: return null
        val questions =
            (p["questions"] as? JsonArray ?: return null).mapNotNull { e ->
                val q = e as? JsonObject ?: return@mapNotNull null
                val options =
                    (q["options"] as? JsonArray).orEmpty().mapNotNull { o ->
                        val obj = o as? JsonObject ?: return@mapNotNull null
                        QuestionOption(obj.str("label") ?: return@mapNotNull null, obj.str("description"))
                    }
                UserQuestion(
                    id = q.str("id") ?: return@mapNotNull null,
                    question = q.str("question").orEmpty(),
                    header = q.str("header"),
                    options = options,
                    multiSelect = (q["multiSelect"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    detail = q.str("detail"),
                    kind = (q["intent"] as? JsonObject)?.str("kind"),
                    approve = (q["intent"] as? JsonObject)?.str("approve"),
                )
            }
        return QuestionRequest(requestId, sessionId, questions)
    }

    /** The reply dsh expects: each question id exactly once. */
    fun encode(answers: List<QuestionAnswer>): JsonObject =
        buildJsonObject {
            putJsonArray("answers") {
                answers.forEach { a ->
                    addJsonObject {
                        put("id", a.id)
                        putJsonArray("selected") { a.selected.forEach { add(JsonPrimitive(it)) } }
                        if (a.custom != null) put("custom", a.custom)
                    }
                }
            }
        }

    /** Every question answered with nothing: dsh reads it as "the user skipped". */
    fun skipped(questions: List<UserQuestion>): List<QuestionAnswer> = questions.map { QuestionAnswer(it.id, emptyList(), null) }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
