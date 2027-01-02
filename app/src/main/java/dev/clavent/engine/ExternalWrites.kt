package dev.clavent.engine

import dev.clavent.mcp.CallOutcome
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PendingWrites
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** A task grant and automatic approvals cannot authorise a retry with a lost result. */
internal class ExternalWrites(
    private val pending: PendingWrites,
    private val background: Boolean,
    private val confirm: suspend (String) -> Boolean,
) : WriteGuard {
    override suspend fun run(
        name: String,
        args: JsonObject,
        execute: suspend () -> ToolResult,
    ): ToolResult =
        pending.guard(name, args) { retry ->
            val grant = currentCoroutineContext()[TaskCalls.Grant]
            if (retry) {
                if (background || grant != null) {
                    return@guard CallOutcome(ToolResult("Repeating an uncertain action requires the user.", Effect.NEEDS_USER), true)
                }
                if (!withContext(TaskCalls.UserOnly()) { confirm(name) }) {
                    return@guard CallOutcome(ToolResult("The user declined the repeat.", Effect.FAILED), true)
                }
            }
            currentCoroutineContext().ensureActive()
            if (grant == null) {
                CallOutcome(execute(), false)
            } else {
                grant.withLease { CallOutcome(execute(), false) }
                    ?: CallOutcome(ToolResult("The task grant expired.", Effect.FAILED), true)
            }
        }.result
}
