package dev.clavent.futures

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class Drawing(
    val type: DrawingType,
    val points: List<Pair<Long, Double>>,
    val label: String,
)

enum class DrawingType { TREND_LINE, ZONE, LEVEL }

enum class Source { CHAT, SCAN }

/** PENDING: approved, its limit entry waits on the exchange (or its protection is still being placed). */
enum class ProposalStatus { OPEN, PENDING, APPROVED, SKIPPED, EXPIRED, BLOCKED, FAILED }

typealias GateSnapshot = GateResult

@Serializable
data class Proposal(
    val id: String,
    val source: Source,
    val symbol: String,
    val side: Side,
    val entry: Double,
    val stop: Double,
    val tp: Double,
    val invalidation: Double,
    val setup: String,
    val reasoning: String,
    val drawings: List<Drawing>,
    val indicators: Map<String, Double>,
    val lessonsUsed: List<String>,
    val createdAt: Long,
    val expiresAt: Long,
    val gate: GateSnapshot,
    val status: ProposalStatus,
    val contextId: String? = null,
    /** Why the order attempt failed (status FAILED), so a later look can still say it. */
    val failure: String? = null,
    /** When the exchange drops the unfilled limit entry (status PENDING). */
    val pendingUntil: Long? = null,
    /** The proven strategy whose signal this is (ADR-0080); null when the agent analysed it. */
    val strategyId: String? = null,
    val waitMinutes: Int = LimitEntry.LEGACY_MINUTES,
    /** How the trade is run after the fill; null keeps its first stop and target (a strategy's signal, ADR-0080). */
    val management: PositionPlan? = null,
    val maxHoldMs: Long? = null,
    val signalId: String? = null,
    /** Its stop was refused: what filled is sold and the rest withdrawn, and the entry stays PENDING until both are done. */
    val unwinding: Boolean = false,
    /** What trades of this setup had made when it was written; null while there were too few. */
    val expected: Expectation? = null,
    /** How the four judges voted (ADR-0128); empty when nobody was asked. */
    val votes: List<Ballot> = emptyList(),
) {
    val waitMs: Long get() = waitMinutes * 60_000L

    companion object {
        const val VALID_FOR_MS = 15 * 60_000L
    }
}

@Serializable
enum class PositionActionKind { CLOSE, TAKE_PROFIT, CANCEL_ENTRY }

@Serializable
sealed interface Card {
    val id: String
    val contextId: String?

    @SerialName("Promote")
    @Serializable
    data class Promote(
        override val id: String,
        val ruleId: String,
        val hits: Summary,
        override val contextId: String? = null,
        val lessonsUsed: List<String> = emptyList(),
    ) : Card

    /**
     * A learned BLOCK rule judged wrong as a block in most cases (gate scorecard): approving turns it back
     * to WARN. Learned rules only — built-in R/H rules and the order gate floors are never touched by a card.
     */
    @SerialName("Demote")
    @Serializable
    data class Demote(
        override val id: String,
        val ruleId: String,
        val blockRight: Int = 0,
        val blockPartial: Int = 0,
        val blockWrong: Int = 0,
        override val contextId: String? = null,
        val lessonsUsed: List<String> = emptyList(),
    ) : Card

    @SerialName("Threshold")
    @Serializable
    data class Threshold(
        override val id: String,
        val key: RuleKey,
        val old: Double,
        val new: Double,
        val exp: Summary,
        val normal: Summary,
        override val contextId: String? = null,
        val lessonsUsed: List<String> = emptyList(),
    ) : Card

    @SerialName("StopAdvice")
    @Serializable
    data class StopAdvice(
        override val id: String,
        val positionId: String,
        val newStop: Double?,
        val partialFraction: Double?,
        val reason: String,
        override val contextId: String? = null,
    ) : Card

    /**
     * ADR-0043: the agent proposes closing a REAL position, setting its take-profit, or withdrawing a waiting REAL entry.
     * Nothing is sent until the user confirms on the Futures screen (biometric for close and take-profit). No card is filed
     * while the user leaves positions to the agent (ADR-0088).
     */
    @SerialName("PositionAction")
    @Serializable
    data class PositionAction(
        override val id: String,
        val action: PositionActionKind,
        val positionId: String? = null,
        val proposalId: String? = null,
        val price: Double? = null,
        val reason: String = "",
        override val contextId: String? = null,
    ) : Card

    @SerialName("NewRule")
    @Serializable
    data class NewRule(
        override val id: String,
        val ruleId: String,
        override val contextId: String? = null,
        val lessonsUsed: List<String> = emptyList(),
    ) : Card

    /**
     * From before ADR-0079, kept for cards still waiting: the agent proposes one futures setting change with its reason and locally derived evidence.
     * The tool only files this card; nothing is applied until the user approves it (biometric) on a futures screen.
     */
    @SerialName("SettingChange")
    @Serializable
    data class SettingChange(
        override val id: String,
        val setting: FuturesSetting,
        val oldValue: String,
        val newValue: String,
        val reason: String = "",
        val evidenceTrades: Int = 0,
        val evidenceFrom: Long? = null,
        val evidenceTo: Long? = null,
        override val contextId: String? = null,
    ) : Card
}

@Serializable
data class RuleChange(
    val at: Long,
    val key: String,
    val old: Double?,
    val new: Double?,
    val by: String,
    val reason: String,
    val id: String = UUID.randomUUID().toString(),
    val ruleKey: String? = null,
    val oldText: String? = null,
    val newText: String? = null,
    /** How the user approved the change ("biometric"); null for changes that needed no device confirmation. */
    val approval: String? = null,
    /** True when this record is a rejected agent proposal: nothing was applied. */
    val rejected: Boolean = false,
    /** What happened to a learned rule (ADR-0079); null for settings and for the older free-text records. */
    val learned: LearnedAction? = null,
    /** The learned rule as it was before this change, so an undo can put back even a removed one. */
    val rule: LearnedRule? = null,
    /** Counted evidence behind a change the app made on its own; the screen words it in the user's language. */
    val evidence: ChangeEvidence? = null,
    /** The id of the change this record put back. */
    val undoes: String? = null,
    val lessonsUsed: List<String> = emptyList(),
)

enum class LearnedAction { ADDED, TO_BLOCK, TO_WARN, REMOVED }

/**
 * Local numbers behind a change: closed trades and their average R, with [normalAvgR] for an experiment measured
 * against normal trades, or [wrongBlocks] block verdicts out of [trades] for a rule that lost its blocking right.
 */
@Serializable
data class ChangeEvidence(
    val trades: Int,
    val avgR: Double? = null,
    val normalAvgR: Double? = null,
    val wrongBlocks: Int? = null,
)

/** EQUITY_PEAK keeps the account's highest point (ADR-0103). */
enum class JournalEvent { ENTRY, CLOSE, DAY_START, NOTE, GATE, SYSTEM, ATTEMPT, LOSS_LIMIT, EQUITY_PEAK }

@Serializable
data class JournalLine(
    val id: String,
    val at: Long,
    val event: JournalEvent,
    val kind: Kind,
    val text: String,
    val positionId: String? = null,
    val symbol: String? = null,
    val pnl: Double? = null,
    val equity: Double? = null,
    val contextId: String? = null,
)
