package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolResult

/**
 * A4/A5: the step budget of one bubble "Bunu yap" turn. Armed by the bubble when the user confirms the
 * plan preview; while armed, screen tools admit at most [MAX_STEPS] screen-changing (non-READ) steps and
 * refuse the rest without running them. Reads never count, and nothing outside an armed turn is limited.
 * The budget holds counts only — never screen content — and the bubble disarms it when the turn ends.
 */
object ScreenDoBudget {
    const val MAX_STEPS = 3

    /** Every budget refusal starts with this (A9 audit/counters recognise the blocked step by it). */
    const val BLOCKED_PREFIX = "This 'do this' request already used its"

    private val lock = Any()

    @Volatile private var armed = false

    @Volatile private var limit = MAX_STEPS

    @Volatile private var count = 0

    val isArmed: Boolean get() = armed

    val taken: Int get() = count

    val stepLimit: Int get() = limit

    fun arm(maxSteps: Int = MAX_STEPS) {
        synchronized(lock) {
            limit = maxSteps.coerceAtLeast(1)
            count = 0
            armed = true
        }
    }

    fun disarm() {
        synchronized(lock) {
            armed = false
            count = 0
        }
    }

    /** True when a step of [risk] may run now; an admitted non-READ step spends one budget step. */
    fun admit(risk: Risk): Boolean =
        risk == Risk.READ ||
            synchronized(lock) {
                when {
                    !armed -> true
                    count >= limit -> false
                    else -> {
                        count++
                        true
                    }
                }
            }

    /** The result an over-budget step gets instead of running: no target, no screen content, just the stop. */
    fun blocked(): ToolResult =
        ToolResult(
            "$BLOCKED_PREFIX $limit screen-changing steps, so this step was not done. " +
                "Tell the user it stopped at the step limit; do not try it another way.",
            Effect.NEEDS_USER,
        )
}

/** Runs [run] only when the step budget admits it; an over-budget step returns the budget's refusal. */
suspend fun budgeted(
    risk: Risk,
    run: suspend () -> ToolResult,
): ToolResult = if (ScreenDoBudget.admit(risk)) run() else ScreenDoBudget.blocked()
