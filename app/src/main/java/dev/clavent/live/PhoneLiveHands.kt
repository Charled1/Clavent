package dev.clavent.live

import dev.clavent.mcp.AgentStatus
import dev.clavent.mcp.ChatTurns
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * The live talk's hands (ADR-0105): [call] is `McpHandler::call`, so every step meets the same pause gate,
 * PolicyEngine, approval cards, repeat ledger and audit as a chat's call. The talk is a chat turn of its own; ending
 * or stopping it expires its cards and refuses calls that have not started.
 */
class PhoneLiveHands(
    private val call: suspend (String, JsonObject) -> ToolResult,
    private val cards: StateFlow<List<ApprovalCenter.Pending>>,
    private val session: String,
    private val turns: ChatTurns = ChatTurns.shared,
    gate: PauseGate = PauseGate.shared,
    private val status: Flow<String?> = AgentStatus.status,
) : LiveHands {
    @Volatile private var generation = turns.advanceAside(session)

    @Volatile private var ended = false

    private val hold = PhoneHold(gate)

    override suspend fun run(
        call: LiveCall,
        report: (LiveStep) -> Unit,
    ): LiveOutcome {
        if (ended) return LiveOutcome(LiveText.STOPPED, Effect.FAILED)
        val turn = TaskCalls.ChatTurn(generation, session)
        report(LiveStep.Doing(AgentStatus.label(call.tool, call.args)))
        return coroutineScope {
            val watch =
                launch {
                    launch {
                        // The card may be up before this first looks, so only an early "no card" is skipped.
                        cards.map { list -> list.any { it.session == session } }
                            .distinctUntilChanged()
                            .dropWhile { !it }
                            .collect { report(if (it) LiveStep.NeedsYou else LiveStep.Answered) }
                    }
                    // Only a series names its steps; another agent's status is not this call's news.
                    if (call.tool == SERIES) launch { status.filterNotNull().collect { report(LiveStep.Doing(it)) } }
                }
            val result = withContext(TaskCalls.PhoneMcp() + turn) { call(call.tool, call.args) }
            watch.cancelAndJoin()
            LiveOutcome(result.text + if (result.image == null) "" else NO_PICTURE, result.effect)
        }
    }

    override fun hold() = hold.hold()

    override fun release() = hold.release()

    override fun renew() {
        generation = turns.advanceAside(session)
    }

    override fun end() {
        ended = true
        renew()
    }

    private companion object {
        const val SERIES = "screen_do"
        const val NO_PICTURE = "\n[The picture was not sent to the live voice service.]"
    }
}
