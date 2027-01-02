// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/session/Projection.kt (event field names).
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * dsh `session.event` (the inner `event` object of the notification) → [StreamEvent]. Fields as recorded from the
 * real engine (app/src/test/resources/dsh). The reply arrives as one full [StreamEvent.Text] per model step; there
 * are no deltas (like OpenCode, ADR-0019).
 *
 * Subagents run as sessions `root/child`; their events never reach the chat (they must not end the root turn).
 * A turn's tokens are summed from its `assistant/message` usage and reported on `turn/end` (which carries none).
 */
object DshEventMapper {
    /** The engine's default provider-retry count, used when a retry event carries no maximum. */
    private const val DEFAULT_RETRY_MAX_ATTEMPTS = 5L

    private val json = Json { ignoreUnknownKeys = true }

    /** root session id -> tokens of the turn in progress. */
    private val turnTokens = ConcurrentHashMap<String, Long>()

    fun map(
        sessionId: String,
        event: JsonObject,
    ): List<StreamEvent> {
        if (sessionId.contains('/')) return emptyList()
        val data = event["data"] as? JsonObject ?: JsonObject(emptyMap())
        return when (event.str("type")) {
            "turn/start" -> {
                turnTokens[sessionId] = 0L
                if (data.int("turn") == 1) listOf(StreamEvent.Init(sessionId)) else emptyList()
            }
            "assistant/message" -> {
                tokensOf(data["usage"] as? JsonObject).takeIf { it > 0 }?.let { n -> turnTokens.merge(sessionId, n, Long::plus) }
                val content = (data["message"] as? JsonObject)?.get("content")
                val text = textOf(content)
                val thought = textOf(content, "reasoning")
                listOfNotNull(
                    thought.takeIf { it.isNotEmpty() }?.let { StreamEvent.Reasoning(it) },
                    text.takeIf { it.isNotEmpty() }?.let { StreamEvent.Text(it) },
                )
            }
            "tool/call" -> {
                val callId = data.str("callId") ?: return emptyList()
                val args = data.str("arguments")?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                listOf(StreamEvent.ToolUse(callId, data.str("name").orEmpty(), StreamParser.summarize(args)))
            }
            "tool/result" -> {
                // A copy the engine wrote over an older result to save room (compaction, focus.js): only the model sees it. Taken
                // as a new result it would replace the full text of the step and judge the old call a second time.
                if (event["surfaceOp"] is JsonObject) return emptyList()
                val msg = data["message"] as? JsonObject ?: return emptyList()
                val callId = msg.str("toolCallId") ?: return emptyList()
                val isError = msg.bool("isError") == true || data["error"] is JsonObject
                listOf(StreamEvent.ToolResult(callId, textOf(msg["content"]), isError, imageOf(msg["content"])))
            }
            "todo/write" -> {
                val todos = (data["todos"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                val items =
                    todos.map { Step(it.str("content").orEmpty(), stepState(it.str("status"))) }
                        .filterNot { isRawData(it.text) }
                val replanning = (data["replanning"] as? JsonPrimitive)?.booleanOrNull == true
                val revision = (data["revision"] as? JsonPrimitive)?.intOrNull ?: 0
                listOf(StreamEvent.Steps(items.count { it.state == StepState.DONE }, items.size, items, replanning, revision))
            }
            "turn/pace" -> {
                fun num(key: String) = data.long(key)?.toInt() ?: 0
                listOf(StreamEvent.Pace(num("steps"), num("again"), data.str("tool").orEmpty().removePrefix("mcp__phone__"), num("times")))
            }
            "plan/mode" -> listOfNotNull(data.bool("active")?.let { StreamEvent.PlanMode(it) })
            "job/registered", "job/settled" -> {
                val id = data.str("jobId") ?: return emptyList()
                val info =
                    JobInfo(
                        id = id,
                        kind = data.str("kind").orEmpty(),
                        label = data.str("label").orEmpty(),
                        startedAt = data.long("startedAt") ?: 0L,
                        status = data.str("status") ?: JobInfo.RUNNING,
                        finishedAt = data.long("finishedAt"),
                        detail = data.str("detail"),
                    )
                listOf(StreamEvent.Job(info))
            }
            "llm/retry" -> {
                // Field names follow the engine's retry event as recorded in fixtures; absent fields fall back to
                // the first retry of five (the engine's default policy) so the notice never lies blank.
                fun num(vararg keys: String): Long? = keys.firstNotNullOfOrNull { data.long(it) } ?: keys.firstNotNullOfOrNull { event.long(it) }
                val attempt =
                    (num("attempt", "attemptNumber", "retry", "retryNumber", "n") ?: 1L).toInt().coerceAtLeast(1)
                val maxAttempts =
                    (
                        num("maxAttempts", "maxRetries", "max", "attempts", "totalAttempts")
                            ?: DEFAULT_RETRY_MAX_ATTEMPTS
                    ).toInt().coerceAtLeast(1)
                val delayMs = num("delayMs", "delayMillis", "backoffMs", "waitMs", "retryAfterMs", "delay")
                listOf(StreamEvent.Retrying(attempt, maxAttempts, delayMs))
            }
            "turn/end" -> {
                val tokens = turnTokens.remove(sessionId) ?: 0L
                val reason = data["reason"] as? JsonObject
                val isError = reason?.str("kind") == "error"
                // Message plus provider code/status (e.g. "Incorrect API key provided AUTH 401") so the chat can
                // classify the failure instead of showing the raw English line (UX bulgusu 1).
                val message =
                    (reason?.get("error") as? JsonObject)?.let { err ->
                        val main = err.str("message")
                        listOfNotNull(main, err.str("code")?.takeIf { it != main }, err.str("status"))
                            .joinToString(" ")
                            .takeIf { it.isNotBlank() }
                    }
                val usd = data.str("costUsd")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
                listOf(StreamEvent.Done(sessionId, isError, if (isError) message else null, usd, emptyList(), tokens))
            }
            // Written by the app itself (engine death, provider failure outside a turn).
            "app/error" -> {
                val tokens = turnTokens.remove(sessionId) ?: 0L
                listOf(StreamEvent.Done(sessionId, true, data.str("message"), null, emptyList(), tokens))
            }
            else -> emptyList()
        }
    }

    /** input + cache read/write + output, the per-turn quota number (disjoint counts, see Projection.kt `Usage`). */
    private fun tokensOf(usage: JsonObject?): Long {
        usage ?: return 0L

        fun n(vararg k: String) = k.firstNotNullOfOrNull { usage.long(it) } ?: 0L
        return n("inputTokens", "input") + n("cacheReadTokens", "cacheRead") +
            n("cacheWriteTokens", "cacheWrite") + n("outputTokens", "output")
    }

    private fun textOf(
        content: JsonElement?,
        type: String = "text",
    ): String =
        when (content) {
            is JsonArray ->
                content
                    .mapNotNull { (it as? JsonObject)?.takeIf { o -> o.str("type") == type }?.str("text") }
                    .joinToString("\n")
                    .trim()
            is JsonPrimitive -> if (type == "text") content.contentOrNull.orEmpty() else ""
            else -> ""
        }

    /** First inline image block of a tool result (mime to base64); capped so one step cannot flood the chat. */
    private fun imageOf(content: JsonElement?): Pair<String, String>? {
        val arr = content as? JsonArray ?: return null
        for (el in arr) {
            val o = el as? JsonObject ?: continue
            if (o.str("type") != "image") continue
            val source = o["source"] as? JsonObject
            val data = o.str("data") ?: source?.str("data") ?: continue
            if (data.isEmpty() || data.length > 1_400_000) continue
            val mime = o.str("mimeType") ?: o.str("mime_type") ?: source?.str("media_type") ?: "image/png"
            return mime to data
        }
        return null
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
}
