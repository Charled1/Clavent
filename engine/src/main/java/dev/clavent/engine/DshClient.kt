// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineCalls.kt,
// core/session/SessionStore.kt, core/session/SessionOpen.kt; docs/ENGINE-CONTRACT.md section 2.
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
package dev.clavent.engine

import dev.clavent.chat.Attachment
import dev.clavent.chat.JobInfo
import dev.clavent.chat.JobRpc
import dev.clavent.chat.SubagentCards
import dev.clavent.chat.SubagentRow
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.Refusal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// ApprovalRequest lives in :mcp (dev.clavent.engine package, G2/A1); same package, no import needed.

/** What the engine channel delivers: `session.event`s in wire order, then [Closed] once when the channel ends. */
sealed interface DshUpdate {
    data class Event(val sessionId: String, val event: JsonObject) : DshUpdate

    data object Closed : DshUpdate
}

/** Typed dsh SDK calls over [JsonRpcPeer]. The permission preset is always `workspace-write` (full
 *  access is never sent as the preset); full approval is reported alongside it, per prompt, so the
 *  engine's loop guard never asks there (dongu-korumasi slice 4). */
class DshClient(private val peer: JsonRpcPeer) {
    /** Answers an engine approval card: true is "allowed-once", false is "rejected". */
    @Volatile
    var approvals: suspend (ApprovalRequest) -> ApprovalAnswer =
        { ApprovalAnswer.refused(Refusal.ERROR) }

    /**
     * Answers the agent's `ask_user_question` (`user-question/ask`). Null: the app does not offer questions at
     * initialize, so dsh answers them itself (an unattended task run). Set it before [initialize].
     */
    @Volatile
    var questions: (suspend (QuestionRequest) -> List<QuestionAnswer>)? = null

    /**
     * Full approval is on (wired by the app process, which owns the mode): sent with every prompt's
     * permission call so the engine's loop guard never asks there. Default false (task engines are
     * unattended and ask nothing anyway).
     */
    @Volatile
    var fullApproval: () -> Boolean = { false }

    /**
     * The user's parametric agent limits (Settings › Agent limits), re-sent with every prompt's
     * permission call like [fullApproval] and clamped again in the engine. Default: today's values.
     */
    @Volatile
    var agentLimits: () -> AgentLimits = { AgentLimits() }

    /** dsh gave up on a question (`user-question.cancelled`): the request id. Delivered while notifications are collected. */
    @Volatile
    var questionCancelled: (String) -> Unit = {}

    /** `session.event` notifications as (sessionId, event), in wire order. Single collector. */
    val events: Flow<Pair<String, JsonObject>> =
        peer.notifications.mapNotNull { (method, params) ->
            if (method == "user-question.cancelled") params.str("requestId")?.let { questionCancelled(it) }
            if (method != "session.event") return@mapNotNull null
            val sessionId = params.str("sessionId") ?: return@mapNotNull null
            val event = params["event"] as? JsonObject ?: return@mapNotNull null
            sessionId to event
        }

    /**
     * [events] plus the end of the channel; completes after [DshUpdate.Closed]. No replay: subscribe before the first
     * request (EngineRelay.attach does).
     */
    val updates: Flow<DshUpdate> =
        peer.notifications.transformWhile { (method, p) ->
            if (method == "user-question.cancelled") p.str("requestId")?.let { questionCancelled(it) }
            when (method) {
                JsonRpcPeer.CLOSED_METHOD -> {
                    emit(DshUpdate.Closed)
                    false
                }
                "session.event" -> {
                    val sid = p["sessionId"]?.jsonPrimitive?.contentOrNull
                    val ev = p["event"] as? JsonObject
                    if (sid != null && ev != null) emit(DshUpdate.Event(sid, ev))
                    true
                }
                else -> true
            }
        }

    /** The engine channel ended (engine exit or [close]). */
    val isClosed: Boolean get() = peer.isClosed

    /** Closes the channel without asking the engine (it may already be gone). */
    fun close() = peer.close()

    init {
        peer.onRequest = { method, params ->
            when (method) {
                "approval/request" -> {
                    val req =
                        ApprovalRequest(
                            sessionId = params["sessionId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            toolName = params["toolName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            reason = params["reason"]?.jsonPrimitive?.contentOrNull,
                            input = (params["input"] as? JsonObject) ?: JsonObject(emptyMap()),
                        )
                    val answer = approvals(req)
                    buildJsonObject {
                        put("outcome", if (answer.allowed) "allowed-once" else "rejected")
                        // A9: why it was refused, so the engine does not call every refusal the user's.
                        answer.refusal?.let { put("reason", it.code) }
                        answer.detail?.let { put("detail", it.take(300)) }
                    }
                }
                "user-question/ask" -> ask(params)
                else -> throw JsonRpcException(JsonRpcPeer.METHOD_NOT_FOUND, "method not found: $method")
            }
        }
    }

    suspend fun initialize(
        provider: String,
        model: String,
        effort: String?,
        cwd: String? = null,
    ) {
        peer.request(
            "initialize",
            buildJsonObject {
                if (cwd != null) put("cwd", cwd)
                put("provider", provider)
                put("model", model)
                if (!effort.isNullOrEmpty()) put("reasoningEffort", effort)
                put("approvalRequests", true)
                if (questions != null) putJsonObject("capabilities") { put("userQuestions", true) }
            },
        )
    }

    /** Returns the messageId of the prompt. */
    suspend fun prompt(
        sessionId: String,
        text: String,
        images: List<Attachment>,
        steer: Boolean,
        /** Tool limits for this turn (ADR-0037 D4); null = unrestricted. A steer keeps the running turn's mode. */
        mode: JsonObject? = null,
        /** The chat's model route for this turn (D.13); null leaves the session's route as it is. A steer keeps it. */
        route: DshRoute? = null,
    ): String {
        setPermission(sessionId)
        if (!steer) {
            setMode(sessionId, mode)
            route?.let { setSessionModel(sessionId, it) }
        }
        val params =
            buildJsonObject {
                put("sessionId", sessionId)
                putJsonArray("contentBlocks") {
                    addJsonObject {
                        put("type", "text")
                        put("text", text)
                    }
                    images.mapNotNull { it.image }.forEach { (mime, data) ->
                        addJsonObject {
                            put("type", "image")
                            put("mimeType", mime)
                            put("data", data)
                        }
                    }
                }
                if (steer) put("mode", "steer")
            }
        val result =
            try {
                peer.request("session/prompt", params)
            } catch (e: JsonRpcException) {
                if (!alreadyExists(e.message)) throw e
                resume(sessionId)
                peer.request("session/prompt", params)
            }
        return (result as? JsonObject)?.get("messageId")?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    /** Removes a message still waiting in the session's inbox (dsh session/updateQueue, action remove). */
    suspend fun removeQueued(
        sessionId: String,
        itemId: String,
    ) {
        peer.request(
            "session/updateQueue",
            buildJsonObject {
                put("sessionId", sessionId)
                put("itemId", itemId)
                putJsonObject("action") { put("kind", "remove") }
            },
        )
    }

    /** Gece tasarımı C: the conversation's subagents for the chat's cards (engine plugin-guard/subagent-stop.js). */
    suspend fun subagentList(sessionId: String): List<SubagentRow> = SubagentCards.parse(peer.request("android/subagent/list", buildJsonObject { put("sessionId", sessionId) }))

    /** Gece tasarımı C: stops one subagent and what it started; its partial work reaches the main task. */
    suspend fun subagentStop(
        sessionId: String,
        agentId: String,
    ) {
        peer.request(
            "android/subagent/stop",
            buildJsonObject {
                put("sessionId", sessionId)
                put("agent", agentId)
            },
        )
    }

    /** One chat's model route (D.13, engine plugin-guard/session-model.js); used from its next model request. */
    suspend fun setSessionModel(
        sessionId: String,
        route: DshRoute,
    ) {
        peer.request(
            "android/session/model",
            buildJsonObject {
                put("sessionId", sessionId)
                put("provider", route.provider)
                put("model", route.model)
                if (!route.effort.isNullOrEmpty()) put("reasoningEffort", route.effort)
            },
        )
    }

    /** How long each of [routes] can be told to think (engine plugin-guard, `android/models/reasoning`), by [routeKey]. */
    suspend fun thinkLevels(routes: List<DshRoute>): Map<String, ThinkLevels> =
        ThinkLevels.read(
            peer.request(
                "android/models/reasoning",
                buildJsonObject {
                    putJsonArray("models") {
                        routes.forEach { route ->
                            addJsonObject {
                                put("provider", route.provider)
                                put("model", route.model)
                            }
                        }
                    }
                },
            ),
        )

    /** E13: this chat's background jobs (engine plugin-guard/jobs-ext.js). */
    suspend fun jobList(sessionId: String): List<JobInfo> = JobRpc.list(peer.request("android/job/list", buildJsonObject { put("sessionId", sessionId) }))

    /** E13: the last ≤ 8 KB a job printed; never moves the model's own read position. */
    suspend fun jobOutput(
        sessionId: String,
        jobId: String,
    ): JobRpc.Output =
        JobRpc.output(
            peer.request(
                "android/job/output",
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("jobId", jobId)
                },
            ),
        )

    /** E13: the user stops one of this chat's jobs. */
    suspend fun jobKill(
        sessionId: String,
        jobId: String,
    ) {
        peer.request(
            "android/job/kill",
            buildJsonObject {
                put("sessionId", sessionId)
                put("jobId", jobId)
            },
        )
    }

    /**
     * A new session [childSessionId] seeded with [sessionId]'s log before [beforeMessageId] (D.13, engine
     * plugin-guard/session-fork.js). [ForkResult.inherited]: events copied (0 = nothing written, the next prompt
     * creates it); [ForkResult.closers]: the child's synthetic closing events, which the app logs after its copy.
     */
    suspend fun fork(
        sessionId: String,
        childSessionId: String,
        beforeMessageId: String,
    ): ForkResult {
        val r =
            peer.request(
                "android/session/fork",
                buildJsonObject {
                    put("sessionId", sessionId)
                    put("childSessionId", childSessionId)
                    put("beforeMessageId", beforeMessageId)
                },
            )
        val o = r as? JsonObject
        val inherited = (o?.get("inherited") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val closers = (o?.get("closers") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return ForkResult(inherited, closers)
    }

    data class ForkResult(val inherited: Int, val closers: List<JsonObject>)

    suspend fun resume(sessionId: String) {
        peer.request("session/resume", buildJsonObject { put("sessionId", sessionId) })
    }

    suspend fun setPermission(sessionId: String) {
        peer.request(
            "android/session/permission",
            buildJsonObject {
                put("sessionId", sessionId)
                put("preset", PRESET)
                put("fullApproval", fullApproval())
                put("limits", agentLimits().toJsonObject())
            },
        )
    }

    suspend fun setMode(
        sessionId: String,
        mode: JsonObject? = null,
    ) {
        peer.request(
            "android/session/mode",
            buildJsonObject {
                put("sessionId", sessionId)
                put("mode", mode ?: JsonNull)
            },
        )
    }

    suspend fun shutdown() {
        peer.request("shutdown", JsonObject(emptyMap()))
    }

    suspend fun accountState(): JsonObject = peer.request("account/state", JsonObject(emptyMap())).jsonObject

    suspend fun startAccountSignIn(): JsonObject = peer.request("account/sign-in/start", JsonObject(emptyMap())).jsonObject

    suspend fun cancelAccountSignIn(attemptId: String): JsonObject = peer.request("account/sign-in/cancel", buildJsonObject { put("attemptId", attemptId) }).jsonObject

    suspend fun signOutAccount(): JsonObject = peer.request("account/sign-out", JsonObject(emptyMap())).jsonObject

    private suspend fun ask(p: JsonObject): JsonElement {
        val handler = questions ?: throw JsonRpcException(JsonRpcPeer.METHOD_NOT_FOUND, "user questions are not offered")
        val req = UserQuestions.parse(p) ?: throw JsonRpcException(-32602, "bad user-question/ask")
        return UserQuestions.encode(handler(req))
    }

    companion object {
        const val PRESET = "workspace-write"
        private val ALREADY_EXISTS = Regex("""^session "[^"]+" already exists$""")

        fun alreadyExists(message: String?): Boolean = message != null && ALREADY_EXISTS.matches(message.trim())

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
