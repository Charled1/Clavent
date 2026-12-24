package dev.clavent.futures

import kotlinx.serialization.Serializable

enum class Kind { REAL, PAPER, EXPERIMENT, SHADOW }

/** TIME, INVALIDATION and MOMENTUM are closes by the trade's own plan ([PositionPlan]). */
enum class ExitReason { STOP, TP, MANUAL, LIQUIDATION_GUARD, TIME, INVALIDATION, MOMENTUM }

@Serializable
data class Experiment(
    val key: RuleKey,
    val value: Double,
)

@Serializable
data class Position(
    val id: String,
    val kind: Kind,
    val proposalId: String?,
    val symbol: String,
    val side: Side,
    val entry: Double,
    val qty: Double,
    val stop: Double,
    val tp: Double,
    val openedAt: Long,
    val lastCandleTime: Long,
    val experiment: Experiment? = null,
    val closedAt: Long? = null,
    val exit: Double? = null,
    val exitReason: ExitReason? = null,
    val pnl: Double? = null,
    val r: Double? = null,
    val setup: String? = null,
    val triggeredRules: List<String> = emptyList(),
    val realizedPnl: Double = 0.0,
    val stopKnown: Boolean = true,
    val tpKnown: Boolean = true,
    val originalQty: Double? = null,
    val unrealizedPnl: Double? = null,
    val appliedIncomeIds: Set<String> = emptySet(),
    val contextId: String? = null,
    val reconciliationUnknown: Boolean = false,
    val initialRisk: Double? = null,
    val localCloseVersion: Int = 0,
    val incomeSyncedLocalCloseVersion: Int = 0,
    /** A paper limit entry that has not been reached yet waits until then; null once open. */
    val pendingUntil: Long? = null,
    /** A paper limit entry that was never reached; the stores leave it out. */
    val unfilled: Boolean = false,
    /** Virtual margin this paper trade holds. */
    val margin: Double? = null,
    /** The virtual portfolio (its reset time) a paper trade belongs to. */
    val portfolio: Long = 0L,
    /** Opened by the app for a found setup; it costs no analysis quota. */
    val auto: Boolean = false,
    /** A quality rule of the real gate refused this setup; kept out of the normal baseline experiments are compared with. */
    val ruleBlocked: Boolean = false,
    /** How the trade is run after the fill; null keeps its first stop and target. */
    val management: PositionPlan? = null,
    /** The price that ends the thesis, from the proposal. */
    val invalidation: Double? = null,
    /** Partial targets of [management] already taken: 0, 1 or 2. */
    val planStep: Int = 0,
    /** Why the last step of the plan was refused; null once one went through. */
    val planFailure: String? = null,
    val excursion: Excursion? = null,
    val maxHoldMs: Long? = null,
    val fundingNet: Double = 0.0,
    val commissionNet: Double = 0.0,
    /** A virtual trade is charged the funding the exchange really took, up to here; null while its plan estimates it. */
    val fundedUntil: Long? = null,
)
