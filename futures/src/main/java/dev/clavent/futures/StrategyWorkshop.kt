package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gives the agent time of its own to invent strategies: once a day while automatic scanning is on and fewer than
 * [ENOUGH] strategies run, or when the user asks for it. With enough of them running it comes back once a week, as long as
 * one has live trades to learn from and no variant racing it yet (ADR-0094). One model run at a time.
 */
class StrategyWorkshop(
    private val store: FuturesStore,
    private val lab: StrategyLab,
    private val enabled: () -> Boolean,
    private val lastRun: () -> Long,
    private val setLastRun: (Long) -> Unit,
    private val clock: () -> Long,
    private val run: suspend (String) -> RunResult,
) {
    sealed interface State {
        data object Idle : State

        data class Working(val since: Long) : State

        /** The last run ended without a result because the model could not be used. */
        data class Failed(val why: String) : State
    }

    private val working = AtomicBoolean(false)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Whether the daily search should start now. The search itself takes minutes, so the caller runs it on its own. */
    fun due(): Boolean {
        val rested = clock() - lastRun()
        if (working.get() || !enabled() || rested < DAY) return false
        val active = store.strategies().filter { it.active }
        if (active.size >= StrategyLab.MAX_ACTIVE) return false
        val incumbents = active.filter { !it.racing }
        if (incumbents.size < ENOUGH) return true
        return rested >= WEEK && incumbents.any { s -> active.none { it.lineage?.rival == s.id } && learned(s) }
    }

    private fun learned(strategy: Strategy) = store.strategyTrades(strategy.id).count { it.counts } >= StrategyJudge.MIN_LIVE

    /** Lets the agent look for a strategy now. Does nothing while it is already looking. */
    suspend fun search() {
        if (!working.compareAndSet(false, true)) return
        var end: State = State.Idle
        try {
            val now = clock()
            setLastRun(now)
            lab.clearBench()
            _state.value = State.Working(now)
            val result = run(PROMPT)
            if (!result.ok) end = State.Failed(result.text.take(MAX_WHY))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            end = State.Failed(error.message.orEmpty().take(MAX_WHY))
        } finally {
            // A model that could not be used is asked again after a few hours, not only tomorrow.
            if (end is State.Failed) setLastRun(clock() - DAY + RETRY)
            _state.value = end
            working.set(false)
        }
    }

    companion object {
        const val ENOUGH = 3
        private const val DAY = 24 * 60 * 60_000L
        private const val WEEK = 7 * DAY
        private const val RETRY = 3 * 60 * 60_000L
        private const val MAX_WHY = 200

        val TOOLS: Set<String> =
            setOf("mcp__phone__futures_lab", "mcp__phone__futures_strategy", "mcp__phone__futures_lessons", "mcp__phone__market_data")

        private const val PROMPT =
            "Run the strategy workshop of the vadeli-analiz skill. Start with futures_lab without arguments and learn from what " +
                "runs and what failed. Then invent new entry rules from different ideas about why a market should pay, test them with " +
                "futures_lab, and put at most two that hold in every period to their exam with futures_strategy. Retire a running " +
                "strategy when its live trades no longer support it. When a running strategy's live trades show one clear weakness, one " +
                "of the two may instead be a variant of it (parent_id) that changes only that. Finding nothing good enough is a valid result: never force an " +
                "exam. Write name and how in the user's language. Use futures tools only; never propose or send an order."
    }
}
