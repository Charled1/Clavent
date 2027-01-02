package dev.clavent.mcp

import dev.clavent.diag.DiagLog
import dev.clavent.policy.Decision
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.screen.ScreenHandover
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Minimal MCP (JSON-RPC 2.0) handler: initialize, ping, tools/list, tools/call.
 * Transport-agnostic so it can be unit tested; McpHttpServer wires it to Streamable HTTP.
 */
class McpHandler(
    tools: List<PhoneTool>,
    private val policy: PolicyEngine,
    private val grantIsLive: (TaskCalls.Grant?) -> Boolean = { it == null || it.isLive() },
    private val observer: CallObserver? = null,
    /** Each call of a task run, with the task it belongs to: what a goal's step may point at (ADR-0106). */
    private val taskCall: (taskId: String, name: String, result: ToolResult, refused: Boolean) -> Unit = { _, _, _, _ -> },
    /** Side effects whose result is unknown (audit C.11); their exact repeat is asked first. */
    private val ledger: UnknownLedger = UnknownLedger(),
    /** Title and detail of the repeat card (string resources, wired in ToolRegistry). */
    private val retryText: () -> Pair<String, String> = { "Repeat?" to "This action may already have been done." },
    /** The chat turn that owns main-token calls (audit C.11). */
    private val chatTurns: ChatTurns = ChatTurns.shared,
    /** The user's Pause (D.14): every call waits here before policy. */
    private val pause: PauseGate = PauseGate.shared,
    /** The result of a call the user stopped while paused (string resource, wired in ToolRegistry). */
    private val stoppedText: () -> String = { "The user stopped this action while it was paused; it did not run." },
    /** R25: a tool's own run time before it is cut off (approval waits excluded; see [RunDeadline.limitFor]). */
    private val runLimitMs: Long = RunDeadline.LIMIT_MS,
    private val pendingWrites: PendingWrites? = null,
) : McpRequestHandler {
    private val tools = tools.associateBy { it.name }
    private val attempts = CallAttempts()

    private val readBack = ReadBack(this.tools.values)

    /** A fresh, related observation is required before repeating an unverified action. */
    private val unverified = UnknownLedger()

    init {
        // Tasarım 5 · şablon "Dene": the trial keeps only these tools in its allow-list.
        readOnlyNames = tools.filter { it.risk == Risk.READ }.map { it.name }.toSet()
    }

    /** Every tool as it is offered now. */
    val all: List<PhoneTool> = tools

    /** Risk of a tool by name, or null when there is no such tool (the connector gate fails closed on null). */
    fun riskOf(name: String): Risk? = tools[name]?.risk

    /** What [name] does and takes, as the model sees it; null when there is no such tool. */
    fun aboutOf(name: String): String? = tools[name]?.let { "${it.description.trim()}\narguments: ${it.inputSchema["properties"] ?: "none"}" }

    internal fun groupOf(name: String): String? = tools[name]?.group

    /**
     * The card a connector step carrying notification text must pass before it runs: WRITE tools are never asked
     * by [PolicyEngine.check], so the runner asks through the policy context instead — with the tool's own verb
     * and summary, inside `TaskCalls.AlwaysAsk` (auto mode, full approval and the quiet window cannot skip it).
     * READ needs no card; DANGEROUS and unknown tools get none either, they are refused.
     */
    suspend fun askUntrustedStep(
        name: String,
        args: JsonObject,
    ): Boolean {
        val tool = tools[name]
        return when {
            tool == null || tool.risk == Risk.DANGEROUS -> false
            tool.risk == Risk.READ -> true
            else ->
                withContext(TaskCalls.AlwaysAsk()) {
                    policy.context(tool).requestApproval("Clavent: ${tool.verb}", tool.summarize(args))
                }
        }
    }

    /** Returns null for notifications (no id), which the transport answers with 202. */
    override suspend fun handle(message: JsonElement): JsonElement? {
        if (message !is JsonObject) return error(JsonNull, INVALID_REQUEST, "Expected a JSON-RPC object")
        val id = message["id"]
        val method =
            (message["method"] as? JsonPrimitive)?.contentOrNull
                ?: return error(id ?: JsonNull, INVALID_REQUEST, "Missing method")
        if (id == null) return null

        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        return when (method) {
            "initialize" -> result(id, initialize(params))
            "ping" -> result(id, JsonObject(emptyMap()))
            "tools/list" -> result(id, listTools())
            "tools/call" -> callTool(id, params)
            else -> error(id, METHOD_NOT_FOUND, "Unknown method: $method")
        }
    }

    private fun initialize(params: JsonObject): JsonObject {
        val requested = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        val version = if (requested in SUPPORTED_VERSIONS) requested!! else SUPPORTED_VERSIONS.first()
        return buildJsonObject {
            put("protocolVersion", version)
            putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
            putJsonObject("serverInfo") {
                put("name", "phone-mcp")
                put("version", "0.0.1")
            }
        }
    }

    private fun listTools(): JsonObject =
        buildJsonObject {
            put(
                "tools",
                buildJsonArray {
                    tools.values.forEach { tool ->
                        add(
                            buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("inputSchema", DryRun.schema(tool))
                                putJsonObject("annotations") {
                                    put("readOnlyHint", tool.risk == Risk.READ)
                                    put("destructiveHint", tool.risk == Risk.DANGEROUS)
                                }
                                // ADR-0050: the engine reads these (there is no androidBridge descriptor on the phone).
                                putJsonObject("_meta") {
                                    put("group", tool.group)
                                    put("risk", tool.risk.name.lowercase())
                                    put("entry", tool.entry)
                                    put("batchable", tool.batchable)
                                    put("verb", tool.verb)
                                    // ADR-0082: the engine's self-check sends the agent to these.
                                    val checks = readBack.readersOf(tool.name)
                                    if (checks.isNotEmpty()) put("checks", JsonArray(checks.map(::JsonPrimitive)))
                                }
                            },
                        )
                    }
                },
            )
        }

    /** Offer a read-only lookup, never silently substitute a different action. */
    private suspend fun unknownTool(name: String): String {
        val grant = currentCoroutineContext()[TaskCalls.Grant]
        val words =
            name.take(128).removePrefix("mcp__phone__").lowercase().split('_', '-')
                .filter { it.length >= 3 && it !in setOf("get", "read", "list", "set", "find", "search") }
        val matches =
            tools.values.asSequence()
                .filter { it.risk == Risk.READ && (grant == null || grant.allows(it.name)) }
                .map { it.name to it.name.split('_').count { word -> word in words } }
                .filter { it.second > 0 }.sortedByDescending { it.second }.take(3).map { it.first }.toList()
        val hint = if (matches.isEmpty()) "" else " Related read-only tools: ${matches.joinToString()}."
        return "Unknown tool: $name.$hint Check tools/list for the exact name and schema."
    }

    private suspend fun callTool(
        id: JsonElement,
        params: JsonObject,
    ): JsonElement {
        val name =
            (params["name"] as? JsonPrimitive)?.contentOrNull
                ?: return error(id, INVALID_PARAMS, "Missing tool name")
        if (name !in tools) return error(id, INVALID_PARAMS, unknownTool(name))
        val args =
            when (val supplied = params["arguments"]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> supplied
                else -> return error(id, INVALID_PARAMS, "Tool arguments must be a JSON object. No action was taken.")
            }
        return result(id, toolContent(call(name, args)))
    }

    /**
     * policy → grant → tool, the path every tools/call takes. Saved-route replay (İş 4b) calls it directly so a
     * replayed step meets the same policy as a model's call. The observer sees each call once, with its result.
     */
    suspend fun call(
        name: String,
        args: JsonObject,
    ): ToolResult {
        val tool = tools[name] ?: return ToolResult(unknownTool(name), Effect.FAILED)
        // ADR-0064: every ask this call raises (policy or tool-escalated) carries its grant scope; the call's
        // card outcome rides along in TaskCalls.CardApproved so the result can carry the user-approved note.
        return withContext(policy.approvalScope(tool, args) + TaskCalls.CardApproved()) {
            callAdmitted(tool, name, args)
        }
    }

    private suspend fun callAdmitted(
        tool: PhoneTool,
        name: String,
        args: JsonObject,
    ): ToolResult {
        val inTask = currentCoroutineContext()[TaskCalls.Grant] != null
        val outcome = admittedOutcome(tool, name, args)
        observer?.onCall(name, outcome.third, outcome.first, inTask, outcome.second)
        currentCoroutineContext()[TaskCalls.Grant]?.let { taskCall(it.taskId, name, outcome.first, outcome.second) }
        return outcome.first
    }

    /** Result, policy-refused flag and the args the observer sees: pause, dry run, policy, execution. */
    private suspend fun admittedOutcome(
        tool: PhoneTool,
        name: String,
        args: JsonObject,
    ): Triple<ToolResult, Boolean, JsonObject> =
        when {
            !pause.await() -> Triple(ToolResult(stoppedText(), Effect.FAILED), true, args)
            else ->
                dryRun(tool, args)?.let { Triple(it, it.effect == Effect.FAILED, args) }
                    ?: admittedChecked(tool, name, args)
        }

    /** ADR-0047: a dry run changes nothing, so it asks nothing; a hardline tool still refuses it. */
    private suspend fun dryRun(
        tool: PhoneTool,
        args: JsonObject,
    ): ToolResult? {
        if (tool !is DryRunnable || !DryRun.requested(args)) return null
        return if (tool.risk == Risk.DANGEROUS) {
            ToolResult("Denied by policy: '${tool.name}' is blocked by hardline policy.", Effect.FAILED)
        } else {
            dryPreview(tool, args)
        }
    }

    private suspend fun admittedChecked(
        tool: PhoneTool,
        name: String,
        args: JsonObject,
    ): Triple<ToolResult, Boolean, JsonObject> {
        val clean = if (tool is DryRunnable) DryRun.strip(args) else args
        val context = currentCoroutineContext()
        val grant = context[TaskCalls.Grant]
        val turn = context[TaskCalls.ChatTurn]
        val scope =
            when {
                grant != null -> "task:${grant.taskId}:${System.identityHashCode(grant)}"
                turn?.session != null -> "chat:${turn.generation}"
                else -> null
            }
        val ticket = ScreenHandover.shared.ticket()
        // Reserve before the approval wait: two concurrent writes must not produce two cards.
        val execute: suspend () -> CallOutcome = {
            when (val decision = policy.check(tool, clean)) {
                is Decision.Deny -> CallOutcome(ToolResult("Denied by policy: ${decision.reason}", Effect.FAILED), true)
                is Decision.NeedsUser -> CallOutcome(ToolResult(decision.reason, Effect.NEEDS_USER), true)
                Decision.Allow -> {
                    val run: suspend (Boolean) -> CallOutcome = { retry ->
                        repeatRefusal(tool, clean, retry)?.let { CallOutcome(it, true) }
                            ?: CallOutcome(admitted(tool, name, clean, ticket), false)
                    }
                    if (tool.risk == Risk.READ || pendingWrites == null) {
                        run(false)
                    } else {
                        pendingWrites.guard(name, clean, run)
                    }
                }
            }
        }
        val outcome = if (scope == null) execute() else attempts.run(scope, tool, clean, execute)
        return Triple(outcome.result, outcome.refused, clean)
    }

    private suspend fun dryPreview(
        tool: DryRunnable,
        args: JsonObject,
    ): ToolResult =
        runCatching { DryRun.result(tool.preview(DryRun.strip(args))) }
            .getOrElse {
                if (it is CancellationException) {
                    throw it
                } else {
                    ToolResult("Dry run failed: ${it.message}", Effect.FAILED)
                }
            }

    /**
     * Who a call belongs to, for the unknown-result ledger: the task run, the chat turn the call was
     * stamped with, or (session-less stamp) the most recently begun chat.
     */
    private suspend fun owner(): String =
        currentCoroutineContext()[TaskCalls.Grant]?.taskId
            ?: currentCoroutineContext()[TaskCalls.ChatTurn]?.session
            ?: chatTurns.session
            ?: CHAT_OWNER

    /**
     * The exact repeat of a side effect whose result was unknown (audit C.11) is asked first, after policy and before
     * the side effect. A task never asks the user: the repeat is handed to them. A change that only lacked evidence
     * needs no user: its repeat waits until the caller has read the current state. Null lets the call run.
     */
    private suspend fun repeatRefusal(
        tool: PhoneTool,
        args: JsonObject,
        pending: Boolean,
    ): ToolResult? {
        if (tool.risk == Risk.READ) return null
        val owner = owner()
        if (unverified.contains(owner, tool.name, args)) {
            val hint = readBack.hint(tool.name, currentCoroutineContext()[TaskCalls.Grant])
            return ToolResult("$READ_BEFORE_REPEAT $hint", Effect.FAILED)
        }
        if (!pending && !ledger.contains(owner, tool.name, args)) return null
        if (currentCoroutineContext()[TaskCalls.Grant] != null) {
            return ToolResult("Repeating an action whose result was unknown needs the user.", Effect.NEEDS_USER)
        }
        val (title, detail) = retryText()
        // AlwaysAsk: this card is a warning, so full approval mode does not answer it.
        val allowed =
            withContext(TaskCalls.AlwaysAsk()) {
                policy.context(tool).requestApproval(title, detail + "\n\n" + tool.summarize(args))
            }
        if (!allowed) return ToolResult("User declined repeating an action whose result was unknown.", Effect.FAILED)
        ledger.clear(owner, tool.name, args)
        return null
    }

    private suspend fun admitted(
        tool: PhoneTool,
        name: String,
        args: JsonObject,
        ticket: Long,
    ): ToolResult {
        // Policy may have waited on an approval card. Recheck immediately before the side effect starts.
        if (!grantIsLive(currentCoroutineContext()[TaskCalls.Grant])) {
            return ToolResult("The task run is no longer active.", Effect.FAILED)
        }
        // A chat call made by a turn the user has since stopped (or replaced) never starts its side effect.
        val turn = currentCoroutineContext()[TaskCalls.ChatTurn]
        val staleTurn = turn != null && !chatTurns.isCurrent(turn.session, turn.generation)
        if (currentCoroutineContext()[TaskCalls.Grant] == null && staleTurn) {
            return ToolResult("The chat turn that made this call was stopped.", Effect.FAILED)
        }

        val owner = owner()
        val sideEffect = tool.risk != Risk.READ
        val observed = if (sideEffect) null else unverified.beginRead(owner) { readBack.covers(it, name) }
        val started = System.nanoTime()
        val expired = ToolResult("The task run is no longer active.", Effect.FAILED)
        var outcome =
            try {
                val grant = currentCoroutineContext()[TaskCalls.Grant]
                if (grant == null) {
                    runTool(tool, args)
                } else {
                    // The lease closes the check/execute race: revocation blocks new leases and waits for this
                    // admitted call to finish before unregister() returns.
                    grant.withLease {
                        val screen = name.startsWith("screen_") || name == "app_open"
                        val gate = ScreenHandover.shared
                        if (screen && !gate.permits(ticket, grant, name == "screen_read")) {
                            ToolResult("The user took over. Wait for the user to send the app back, then call screen_read before acting.", Effect.NEEDS_USER)
                        } else {
                            runTool(tool, args).also {
                                if (name == "screen_read" && it.effect == Effect.NO_CHANGE) gate.observed(ticket, grant)
                            }
                        }
                    } ?: expired
                }
            } catch (e: CancellationException) {
                // Cut off mid-run: the side effect may have happened. Recorded without suspending.
                if (sideEffect) ledger.record(owner, name, args)
                throw e
            } catch (e: Throwable) {
                DiagLog.error("mcp", "Tool $name failed", e)
                failure(tool, e)
            }
        // Apply the read-back before observers, replay and the repeat ledger see the claimed change.
        if (outcome.effect == Effect.CHANGED || outcome.effect == Effect.SWITCHED_APP) {
            outcome =
                when (outcome.verification) {
                    Verification.CONTRADICTED ->
                        outcome.copy(
                            effect = Effect.UNKNOWN,
                            text = "Read-back contradicted the requested change. Do not report success. $CHECK_FIRST",
                        )
                    Verification.UNVERIFIED ->
                        if (outcome.raw || readBack.showsItself(name)) {
                            outcome
                        } else {
                            outcome.copy(
                                text =
                                    "The result is unverified. " +
                                        readBack.hint(name, currentCoroutineContext()[TaskCalls.Grant]) + "\n" + outcome.text,
                            )
                        }
                    else -> outcome
                }
        }
        runCatching { latencyRecorder?.invoke(name, (System.nanoTime() - started) / 1_000_000) }
        DiagLog.log("tool", "$name ${(System.nanoTime() - started) / 1_000_000} ms ${outcome.effect} ${outcome.text.length} ch")
        if (!grantIsLive(currentCoroutineContext()[TaskCalls.Grant])) {
            outcome =
                ToolResult(
                    "The task run ended before this call completed." + if (sideEffect) " $CHECK_FIRST" else "",
                    if (sideEffect) Effect.UNKNOWN else Effect.FAILED,
                )
        }
        // ADR-0047 R23: a write that changed something reads it back; one that did not is logged (name only) to find it.
        if (sideEffect && outcome.effect == Effect.CHANGED && outcome.verification == null) {
            DiagLog.log(
                "contract",
                "$name changed without verification",
            )
        }
        if (sideEffect) {
            val claimed = outcome.effect == Effect.CHANGED || outcome.effect == Effect.SWITCHED_APP
            if (outcome.effect == Effect.UNKNOWN) ledger.record(owner, name, args) else ledger.clear(owner, name, args)
            if (claimed && outcome.verification == Verification.UNVERIFIED) unverified.record(owner, name, args)
        } else if (outcome.isObservation()) {
            observed?.invoke()
        }
        return withApprovedNote(outcome)
    }

    /**
     * Appends [USER_APPROVED_NOTE] after the tool's own text (outside any `<untrusted>` wrapper inside it) when a
     * card for this call was answered yes; [toolContent] still puts the effect footer last. Raw results are exact
     * machine-read text, and a NEEDS_USER result already reports the user's refusal, so neither carries the note.
     */
    private suspend fun withApprovedNote(result: ToolResult): ToolResult =
        if (
            !result.raw && result.effect != Effect.NEEDS_USER &&
            currentCoroutineContext()[TaskCalls.CardApproved]?.isApproved() == true
        ) {
            result.copy(text = "${result.text}\n\n$USER_APPROVED_NOTE")
        } else {
            result
        }

    /** A tool's exception: a side effect may have run before it threw, so its result is unknown (ADR-0040). */
    private fun failure(
        tool: PhoneTool,
        e: Throwable,
    ): ToolResult =
        if (tool.risk == Risk.READ) {
            ToolResult("Tool failed: ${e.javaClass.simpleName}: ${e.message}", Effect.FAILED)
        } else {
            ToolResult("Tool may have run; its result is unknown (${e.javaClass.simpleName}: ${e.message}). $CHECK_FIRST", Effect.UNKNOWN)
        }

    /** R25: the run limit cut the call. A side effect may have started, so its result is unknown (ADR-0040). */
    private fun overdue(
        tool: PhoneTool,
        limit: Long,
    ): ToolResult {
        DiagLog.log("mcp", "Tool ${tool.name} cut off after ${limit / 1000} s")
        val what = "${tool.name} did not finish within ${limit / 1000} s and was stopped."
        return if (tool.risk == Risk.READ) {
            ToolResult("$what Try again once, or another way.", Effect.FAILED)
        } else {
            ToolResult("$what It may have taken effect. $CHECK_FIRST", Effect.UNKNOWN)
        }
    }

    private suspend fun runTool(
        tool: PhoneTool,
        args: JsonObject,
    ): ToolResult {
        val showStatus = currentCoroutineContext()[TaskCalls.Grant]?.taskId != "futures-scan"
        val step = if (showStatus) AgentStatus.begin(tool, args) else null
        return try {
            val limit = RunDeadline.limitFor(args, runLimitMs)
            val deadline = RunDeadline(limit)
            deadline.run { tool.execute(args, deadline.wrap(policy.context(tool))) } ?: overdue(tool, limit)
        } catch (e: ToolArgumentException) {
            ToolResult("Invalid arguments: ${e.message}", Effect.FAILED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Errors too (e.g. ExceptionInInitializerError): the model gets a readable failure instead of HTTP 500.
            DiagLog.error("mcp", "Tool ${tool.name} failed", e)
            failure(tool, e)
        } finally {
            step?.let(AgentStatus::end)
        }
    }

    private fun toolContent(r: ToolResult) =
        buildJsonObject {
            val effect = r.effect
            put(
                "content",
                JsonArray(
                    listOfNotNull(
                        buildJsonObject {
                            put("type", "text")
                            val text =
                                if (r.raw) {
                                    r.text
                                } else {
                                    "${r.text}\n\neffect: $effect" +
                                        (r.verification?.let { ", verification: $it" } ?: "")
                                }
                            put("text", text)
                        },
                        r.image?.let { img ->
                            buildJsonObject {
                                put("type", "image")
                                put("data", img.base64)
                                put("mimeType", img.mimeType)
                            }
                        },
                    ),
                ),
            )
            put("isError", effect == Effect.FAILED || effect == Effect.NEEDS_USER || effect == Effect.UNKNOWN)
            putJsonObject("_meta") {
                put("effect", effect.name)
                r.verification?.let { put("verification", it.name) }
            }
        }

    private fun result(
        id: JsonElement,
        result: JsonElement,
    ) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun error(
        id: JsonElement,
        code: Int,
        message: String,
    ) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
        }
    }

    companion object {
        /** Names of the reading (Risk.READ) phone tools of the live handler; empty until the service builds it. */
        @Volatile var readOnlyNames: Set<String> = emptySet()
            private set

        /** ADR-0070: tool-latency sink (tool name, run time in ms), wired by the app; null in tests. */
        @Volatile var latencyRecorder: ((String, Long) -> Unit)? = null

        const val CHAT_OWNER = "chat"

        /** Fixed engine-facing note on a result whose call the user approved on its card; never a UI string. */
        const val USER_APPROVED_NOTE = "[user approved this action]"
        private const val CHECK_FIRST = "Read the screen to check whether it happened before repeating it."
        private const val READ_BEFORE_REPEAT =
            "This action already reported success without proof. The repeat did not run. Read the current state first."
        val SUPPORTED_VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
    }
}
