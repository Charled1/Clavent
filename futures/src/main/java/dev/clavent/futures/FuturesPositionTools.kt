package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.JsonObject
import java.util.UUID

internal class FuturesStopProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_stop_propose"
    override val description =
        """
        Tighten the stop of an open REAL position (new_stop) or sell 25-50 percent of it (partial_fraction). A looser stop
        is refused, and so is a partial sale before the stop stands at break-even. While the user leaves trading to you
        it is done at once and the answer starts with DONE, REFUSED or FAILED; otherwise it waits on a card for the user.
        A position with a plan already tightens and sells by itself: step in only when you know better than its plan.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("position_id", "new_stop", "partial_fraction", "reason")
    override val inputSchema =
        schema(listOf("position_id")) {
            str("position_id")
            num("new_stop")
            num("partial_fraction")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val positionId = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val position =
            f.store.positions(Kind.REAL, true).firstOrNull { it.id == positionId && it.contextId == contextId }
                ?: return ToolResult("Open REAL position not found", Effect.FAILED)
        val newStop = args.number("new_stop")
        val fraction = args.number("partial_fraction")
        if ((newStop == null) == (fraction == null)) throw ToolArgumentException("Provide exactly one of new_stop or partial_fraction")
        if (newStop != null) {
            val tighter = if (position.side == Side.LONG) newStop >= position.stop else newStop <= position.stop
            if (!tighter) return ToolResult("Refused: a stop cannot be loosened", Effect.FAILED)
        }
        if (fraction != null && fraction !in 0.25..0.50) return ToolResult("Partial fraction must be between 0.25 and 0.50", Effect.FAILED)
        val step = if (newStop != null) PositionStep.MoveStop(newStop) else PositionStep.TakePart(fraction!!)
        f.executor.act(position.id, step)?.let { return acted(if (newStop != null) "stop moved" else "part sold", it) }
        val card =
            Card.StopAdvice(
                id = "card-${UUID.randomUUID()}",
                positionId = position.id,
                newStop = newStop,
                partialFraction = fraction,
                reason = args.text("reason").orEmpty(),
                contextId = contextId,
            )
        f.store.saveCard(card)
        f.onStopAdvice(position.symbol, card)
        return ToolResult("stop card=${card.id} position=${position.id}", Effect.CHANGED)
    }
}

/** Tells the agent how its own step on the real account went. */
private fun acted(
    what: String,
    result: ExecResult,
): ToolResult =
    when (result) {
        is ExecResult.Done -> {
            val p = result.position
            val state = if (p.closedAt == null) "qty=${p.qty} stop=${p.stop} tp=${p.tp}" else "closed at ${p.exit} pnl_usdt=${p.pnl}"
            ToolResult("DONE: $what. ${p.symbol} $state", Effect.CHANGED)
        }
        is ExecResult.Blocked ->
            ToolResult("REFUSED: ${result.gate.blocks.joinToString("; ") { "${it.rule}: ${it.text}" }}", Effect.FAILED)
        is ExecResult.Failed ->
            if (result.unsure) {
                ToolResult("UNKNOWN: Binance did not answer; it may have gone through. Read futures_account before anything else.", Effect.UNKNOWN)
            } else {
                ToolResult("FAILED: ${untrusted("binance", result.reason)}", Effect.FAILED)
            }
        ExecResult.Cancelled -> ToolResult("DONE: $what", Effect.CHANGED)
        is ExecResult.Waiting -> ToolResult("FAILED: the order still waits on the exchange; try again in a minute", Effect.FAILED)
        ExecResult.Expired, ExecResult.Stopped -> ToolResult("FAILED: nothing was changed", Effect.FAILED)
    }

/** ADR-0043/0088: close, take-profit and cancel-entry, at once while the user leaves trading to the agent, else on a card. */
internal class FuturesActionProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_action_propose"
    override val description =
        """
        Act on the REAL account. action: close (market-close a REAL position, position_id), take_profit (move its
        take-profit to price, which must be on the profit side of the entry), cancel_entry (withdraw a waiting REAL limit
        entry, proposal_id). Ids come from futures_account. While the user leaves trading to you it is done at once and the
        answer starts with DONE, REFUSED or FAILED. Otherwise, and for positions the user opened, it waits on a card the
        user confirms on the Futures screen. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("action", "position_id", "proposal_id", "price", "reason")
    override val inputSchema =
        schema(listOf("action")) {
            str("action")
            str("position_id")
            str("proposal_id")
            num("price")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val action =
            when (args.text("action", true)!!.trim().lowercase()) {
                "close" -> PositionActionKind.CLOSE
                "take_profit", "tp" -> PositionActionKind.TAKE_PROFIT
                "cancel_entry", "cancel" -> PositionActionKind.CANCEL_ENTRY
                else -> throw ToolArgumentException("action must be close | take_profit | cancel_entry")
            }
        val contextId = f.client.contextId()
        val reason = args.text("reason").orEmpty()
        val card: Card.PositionAction
        val symbol: String
        if (action == PositionActionKind.CANCEL_ENTRY) {
            val id = args.text("proposal_id") ?: throw ToolArgumentException("cancel_entry needs proposal_id")
            val p =
                f.store.proposal(id)?.takeIf { it.status == ProposalStatus.PENDING && it.contextId == contextId }
                    ?: return ToolResult("NOT_FOUND: no waiting REAL entry $id", Effect.FAILED)
            if (f.executor.actsAlone(contextId)) {
                val result = f.executor.cancelPending(p.id)
                if (result is ExecResult.Done) {
                    return ToolResult("FILLED: the entry filled first; position=${result.position.id} is open with its stop and target", Effect.CHANGED)
                }
                return acted("entry ${p.symbol} withdrawn", result)
            }
            symbol = p.symbol
            card = Card.PositionAction("card-${UUID.randomUUID()}", action, proposalId = p.id, reason = reason, contextId = contextId)
        } else {
            val id = args.text("position_id") ?: throw ToolArgumentException("${action.name.lowercase()} needs position_id")
            val position =
                f.store.positions(Kind.REAL, true).firstOrNull { it.id == id && it.contextId == contextId }
                    ?: return ToolResult("NOT_FOUND: open REAL position $id", Effect.FAILED)
            val price = args.number("price")
            if (action == PositionActionKind.TAKE_PROFIT) {
                if (price == null || !price.isFinite() || price <= 0.0) throw ToolArgumentException("take_profit needs a positive price")
                val profitSide = if (position.side == Side.LONG) price > position.entry else price < position.entry
                if (!profitSide) {
                    return ToolResult(
                        "REFUSED: a take-profit must be on the profit side of the entry ${position.entry}",
                        Effect.FAILED,
                    )
                }
            }
            val step = if (action == PositionActionKind.CLOSE) PositionStep.Close else PositionStep.MoveTarget(price!!)
            f.executor.act(position.id, step)?.let { return acted(if (action == PositionActionKind.CLOSE) "position closed" else "target moved", it) }
            symbol = position.symbol
            card =
                Card.PositionAction(
                    "card-${UUID.randomUUID()}",
                    action,
                    positionId = position.id,
                    price = price.takeIf { action == PositionActionKind.TAKE_PROFIT },
                    reason = reason,
                    contextId = contextId,
                )
        }
        f.store.saveCard(card)
        f.onActionAdvice(symbol, card)
        return ToolResult(
            "${action.name.lowercase()} card=${card.id} $symbol: waiting for the user on the Futures screen; " +
                "no order was sent.",
            Effect.CHANGED,
        )
    }
}
