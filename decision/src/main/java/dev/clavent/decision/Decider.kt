package dev.clavent.decision

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * One typed question for the decision model (ADR-0037). The model gives judgments; code in [DecisionRules] decides.
 * [id] is never shown to the model by System One; it only keys the answer.
 */
sealed interface Question {
    val id: String
    val instructions: String
}

/** Probability that a statement is true. [yes] and [no] describe, as situations, what each end means. */
data class Noul(
    override val id: String,
    override val instructions: String,
    val yes: String,
    val no: String,
) : Question

/** One option among [options] (name → description); option names are sent to the model, so they describe content. */
data class Choice(
    override val id: String,
    override val instructions: String,
    val options: Map<String, String>,
) : Question

sealed interface Answer

data class NoulAnswer(val p: Double) : Answer

data class ChoiceAnswer(val probs: Map<String, Double>) : Answer

/**
 * Answers typed questions about [state]. Returns null on any transport or format failure (never a guessed "no").
 * The map may lack ids the model did not answer; callers treat a missing id as "no answer".
 */
fun interface Decider {
    suspend fun ask(
        state: JsonObject,
        questions: List<Question>,
    ): Map<String, Answer>?
}

/** POSTs [body] as JSON; the response body on HTTP 200, otherwise null. No body content is ever logged (rule 6). */
internal suspend fun postJson(
    url: String,
    headers: Map<String, String>,
    body: String,
    timeoutMs: Long,
): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val conn =
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs.toInt()
                    readTimeout = timeoutMs.toInt()
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
            try {
                conn.outputStream.use { it.write(body.toByteArray()) }
                if (conn.responseCode != 200) {
                    runCatching { conn.errorStream?.close() }
                    DiagLog.log(TAG, "HTTP ${conn.responseCode}")
                    null
                } else {
                    conn.inputStream.bufferedReader().use { it.readText() }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

private const val TAG = "decision"
