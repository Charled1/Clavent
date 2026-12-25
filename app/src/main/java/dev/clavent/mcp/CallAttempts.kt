package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject

internal data class CallOutcome(val result: ToolResult, val refused: Boolean)

/** Scoped to a handler. Keep only bounded fingerprints, never prompts, arguments or results. */
internal class CallAttempts(private val millis: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private data class Failure(val scope: String, val count: Int, val at: Long)

    private val failures = linkedMapOf<String, Failure>()
    private val activeWrites = mutableSetOf<String>()

    suspend fun run(
        scope: String,
        tool: PhoneTool,
        args: JsonObject,
        action: suspend () -> CallOutcome,
    ): CallOutcome {
        val key = UnknownLedger.key(scope, tool.name, args)
        val write = tool.risk != Risk.READ
        synchronized(this) {
            val previous = failures[key]
            if (previous != null && millis() - previous.at < COOL_DOWN_MS && previous.count >= 2) {
                return CallOutcome(
                    ToolResult(
                        "Two identical attempts failed. This call did not run. Inspect the last error and current state. " +
                            "Correct the inputs or explain the blocker. Do not wait and poll.",
                        Effect.FAILED,
                    ),
                    false,
                )
            }
            if (write && !activeWrites.add(key)) {
                return CallOutcome(
                    ToolResult(
                        "An identical action is still in progress. This duplicate did not run. Check the original result before continuing.",
                        Effect.FAILED,
                    ),
                    false,
                )
            }
        }
        try {
            val result = action()
            if (result.refused) return result
            synchronized(this) {
                val previous = failures.remove(key)
                if (result.result.effect == Effect.FAILED) {
                    val now = millis()
                    val count = if (previous != null && now - previous.at < COOL_DOWN_MS) previous.count + 1 else 1
                    failures[key] = Failure(scope, count, now)
                    if (failures.size > MAX_FAILURES) failures.remove(failures.keys.first())
                } else if (write && result.result.effect != Effect.NO_CHANGE) {
                    // Something changed (a scroll, an opened app): the same lookup may succeed now.
                    failures.values.removeAll { it.scope == scope }
                }
            }
            return result
        } finally {
            if (write) synchronized(this) { activeWrites.remove(key) }
        }
    }

    private companion object {
        const val COOL_DOWN_MS = 30_000L
        const val MAX_FAILURES = 128
    }
}
