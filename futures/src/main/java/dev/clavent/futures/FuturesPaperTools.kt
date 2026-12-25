package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** Virtual (paper) trades, one position's details and the closed-trade history for the agent (A5, A7, 2026-12-05). */
internal fun futuresPaperTools(f: Futures): List<FuturesTool> =
    listOf(FuturesPaperListTool(f), FuturesPaperCancelTool(f), FuturesPositionDetailTool(f), FuturesHistoryTool(f), FuturesLessonsForgetTool(f))

private val VIRTUAL = setOf(Kind.PAPER, Kind.EXPERIMENT, Kind.SHADOW)

private fun num(v: Double?) = v?.let { JsonPrimitive(it) } ?: JsonNull

private fun text(v: String?) = v?.let { JsonPrimitive(it) } ?: JsonNull

/**
 * One position as every futures tool reports it. Times are ISO 8601; R and USDT results are separate fields
 * (`r_multiple`, `pnl_usdt`); margin falls back to entry × qty / leverage when the trade did not record one.
 */
internal fun positionJson(
    p: Position,
    leverage: Int,
    unrealized: Double? = p.unrealizedPnl,
    extra: JsonObject? = null,
) = buildJsonObject {
    put("id", p.id)
    put("kind", p.kind.name)
    put("symbol", p.symbol)
    put("side", p.side.name)
    put("entry", p.entry)
    put("qty", p.qty)
    p.maxHoldMs?.let {
        put("maxHoldMs", it)
        if (p.pendingUntil == null) put("strategyClosesAt", FuturesReadModel.iso(p.openedAt + it))
    }
    if (p.kind == Kind.REAL) {
        put("syncedFundingNet", p.fundingNet)
        put("syncedCommissionNet", p.commissionNet)
    }
    p.management?.let { plan ->
        put("originalQty", p.originalQty ?: p.qty)
        put("partialNet", p.realizedPnl)
        putJsonObject("plan") {
            put("first", plan.level(p.entry, p.tp, plan.first))
            put("second", plan.level(p.entry, p.tp, plan.second))
            put("trim", plan.trim)
            put("partsTaken", p.planStep)
            put("trailAtr", plan.trailAtr)
            put("weakCloses", plan.weakCloses)
            put("invalidation", num(p.invalidation))
            put("closesAt", text(if (p.pendingUntil == null) FuturesReadModel.iso(p.openedAt + plan.holdMinutes * 60_000L) else null))
            put("fundingBps8h", plan.fundingBps8h)
            put("lastFailure", text(p.planFailure))
        }
    }
    put("stop", p.stop)
    put("tp", p.tp)
    put("stopKnown", p.stopKnown)
    put("tpKnown", p.tpKnown)
    put("leverage", leverage)
    put("margin", p.margin ?: (p.entry * p.qty / leverage.coerceAtLeast(1)))
    put("openedAt", FuturesReadModel.iso(p.openedAt))
    put("waitingEntry", p.pendingUntil != null)
    put("expiresAt", text(FuturesReadModel.iso(p.pendingUntil)))
    put("closedAt", text(FuturesReadModel.iso(p.closedAt)))
    put("exit", num(p.exit))
    put("exitReason", text(p.exitReason?.name))
    put("closeReason", text(if (p.closedAt != null) FuturesReadModel.closeReason(p) else null))
    put("pnl", num(p.pnl))
    put("r", num(p.r))
    put("pnl_usdt", num(p.pnl))
    put("r_multiple", num(p.r))
    put("unrealizedPnl", num(unrealized))
    put("setup", text(p.setup))
    put("proposalId", text(p.proposalId))
    extra?.forEach { (k, v) -> put(k, v) }
}

/** An open paper trade has no exchange P/L: priced here from the mark price (one request per symbol). */
private suspend fun paperUnrealized(
    f: Futures,
    rows: List<Position>,
): Map<String, Double> {
    val marks = mutableMapOf<String, Double?>()
    return rows.filter { it.closedAt == null && it.pendingUntil == null && it.unrealizedPnl == null }.mapNotNull { p ->
        val mark = marks.getOrPut(p.symbol) { runCatching { f.client.markPrice(p.symbol) }.getOrNull() } ?: return@mapNotNull null
        p.id to (mark - p.entry) * p.qty * (if (p.side == Side.LONG) 1.0 else -1.0)
    }.toMap()
}

private class FuturesPaperListTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_paper_list"
    override val description =
        """
        List the virtual (paper, experiment, shadow) trades of the current account: open ones by default, or all with
        state "all". Each has its id (for futures_paper_cancel / futures_position_detail), levels, margin, live P/L,
        and for an entry still waiting its expiresAt. count/total say whether limit cut the list.
        Real positions are not listed here; use futures_account. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("state", "limit")
    override val inputSchema =
        schema(emptyList()) {
            str("state")
            int("limit")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val all =
            when (args.text("state") ?: "open") {
                "open" -> false
                "all" -> true
                else -> throw ToolArgumentException("state must be open or all")
            }
        val limit = (args.int("limit") ?: 50).coerceIn(1, 200)
        val contextId = f.client.contextId()
        val matching =
            f.store.positions().filter { it.kind in VIRTUAL && it.contextId == contextId && !it.unfilled && (all || it.closedAt == null) }
                .sortedByDescending { it.openedAt }
        val rows = matching.take(limit)
        val live = paperUnrealized(f, rows)
        val leverage = f.rules().leverage
        val payload =
            buildJsonObject {
                putJsonArray("trades") { rows.forEach { add(positionJson(it, leverage, live[it.id] ?: it.unrealizedPnl)) } }
                put("count", rows.size)
                put("total", matching.size)
                put("has_more", matching.size > rows.size)
            }
        return ToolResult(untrusted("futures-paper", payload.toString()), Effect.NO_CHANGE)
    }
}

private class FuturesPaperCancelTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_paper_cancel"
    override val description =
        """
        Cancel one virtual trade whose limit entry is still waiting (CANCELED; no lesson is written). Answers start with
        a code: CANCELED, NOT_FOUND, ALREADY_CLOSED, NOT_CANCELLABLE (the virtual trade is already open: it runs to its
        stop or TP), REAL_NOT_PAPER (a real position closes only from the Futures screen with the user's confirmation).
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("position_id")
    override val inputSchema = schema(listOf("position_id")) { str("position_id") }

    override suspend fun run(args: JsonObject): ToolResult {
        val id = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val p =
            f.store.positions().firstOrNull { it.id == id && it.contextId == contextId }
                ?: return ToolResult("NOT_FOUND: no trade $id in the current account", Effect.FAILED)
        if (p.kind !in VIRTUAL) {
            return ToolResult(
                "REAL_NOT_PAPER: $id is a REAL position. futures_paper_cancel only cancels waiting virtual entries; a real one closes from the Futures screen with confirmation.",
                Effect.FAILED,
            )
        }
        if (p.closedAt != null) return ToolResult("ALREADY_CLOSED: $id has already ended", Effect.NO_CHANGE)
        if (p.pendingUntil == null) {
            return ToolResult("NOT_CANCELLABLE: virtual trade $id is already open; it runs to its stop or take-profit", Effect.FAILED)
        }
        f.store.savePosition(p.copy(closedAt = f.clock(), unfilled = true))
        return ToolResult("CANCELED: dropped the waiting virtual entry $id", Effect.CHANGED)
    }
}

private class FuturesPositionDetailTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_position_detail"
    override val description =
        """
        One position of the current account, real or virtual, by id: symbol, side, entry, stop, TP, quantity, margin,
        leverage, whether its stop/TP are known on Binance, its plan with the parts already taken, and when closed its exit, closeReason, pnl_usdt and r_multiple.
        Times are ISO 8601. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("position_id")
    override val inputSchema = schema(listOf("position_id")) { str("position_id") }

    override suspend fun run(args: JsonObject): ToolResult {
        val id = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val p =
            f.store.positions().firstOrNull { it.id == id && it.contextId == contextId }
                ?: return ToolResult("NOT_FOUND: no position $id in the current account", Effect.FAILED)
        val live = if (p.kind in VIRTUAL) paperUnrealized(f, listOf(p))[p.id] else null
        val payload = positionJson(p, f.rules().leverage, live ?: p.unrealizedPnl, buildJsonObject { put("realizedPnl", p.realizedPnl) })
        return ToolResult(untrusted("futures-position", payload.toString()), Effect.NO_CHANGE)
    }
}

private class FuturesHistoryTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_history"
    override val description =
        """
        Closed trades of the current account, newest first: symbol, side, entry, exit, qty, pnl_usdt, r_multiple,
        closeReason (STOP, TP, LIQUIDATED, MANUAL, NOT_FILLED; TIME, INVALIDATION, MOMENTUM by its own plan), gateFlags (rules that fired), ISO open/close times, and
        noted (a lesson was written; if not, write one with futures_note and this position_id). Filters: symbol,
        kind (REAL, PAPER, EXPERIMENT, SHADOW), from/to (ISO date or time), limit (default 20, max 200).
        An empty period is an empty list, not an error. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("limit", "symbol", "kind", "from", "to")
    override val inputSchema =
        schema(emptyList()) {
            int("limit")
            str("symbol")
            str("kind")
            str("from")
            str("to")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val limit = (args.int("limit") ?: 20).coerceIn(1, 200)
        val symbol = args.text("symbol")?.uppercase(Locale.ROOT)
        val kind =
            args.text("kind")?.let { k ->
                Kind.entries.firstOrNull { it.name == k.uppercase(Locale.ROOT) }
                    ?: throw ToolArgumentException("kind must be one of " + Kind.entries.joinToString { it.name })
            }
        val from = args.text("from")?.let(::time)
        val to = args.text("to")?.let { time(it) + if (it.length == 10) DAY_MS - 1 else 0 }
        val contextId = f.client.contextId()
        val noted = f.store.lessons().filter { it.contextId == contextId }.map { it.tradeId }.toSet()
        val matching =
            f.store.positions().filter { p ->
                val closed = p.closedAt ?: return@filter false
                p.contextId == contextId && (symbol == null || p.symbol.uppercase(Locale.ROOT) == symbol) &&
                    (kind == null || p.kind == kind) && (from == null || closed >= from) && (to == null || closed <= to)
            }.sortedByDescending { it.closedAt }
        val rows = matching.take(limit)
        val payload =
            buildJsonObject {
                putJsonArray("trades") {
                    rows.forEach { p ->
                        add(
                            buildJsonObject {
                                put("position_id", p.id)
                                put("kind", p.kind.name)
                                put("symbol", p.symbol)
                                put("side", p.side.name)
                                put("entry", p.entry)
                                put("exit", num(p.exit))
                                put("qty", p.originalQty ?: p.qty)
                                put("pnl_usdt", num(p.pnl ?: p.realizedPnl.takeIf { !p.unfilled }))
                                put("r_multiple", num(p.r))
                                put("realizedPnl", num(p.pnl ?: p.realizedPnl.takeIf { !p.unfilled }))
                                put("realizedR", num(p.r))
                                put("closeReason", text(FuturesReadModel.closeReason(p)))
                                putJsonArray("gateFlags") { p.triggeredRules.forEach { add(JsonPrimitive(it)) } }
                                put("openedAt", FuturesReadModel.iso(p.openedAt))
                                put("closedAt", FuturesReadModel.iso(p.closedAt))
                                put("noted", p.id in noted)
                            },
                        )
                    }
                }
                put("count", rows.size)
                put("total", matching.size)
                put("has_more", matching.size > rows.size)
            }
        return ToolResult(untrusted("futures-history", payload.toString()), Effect.NO_CHANGE)
    }

    private fun time(s: String): Long =
        runCatching {
            if (s.length == 10) LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() else Instant.parse(s).toEpochMilli()
        }.getOrElse { throw ToolArgumentException("from/to must be an ISO date (2026-12-05) or time (2026-12-05T10:00:00Z)") }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * Deletes virtual trades and their lessons (user decision 2026-12-05: Clavent may clean out the lessons of the instant-fill
 * days, 2026-12-01 22:58 until the touch-fill build). Real trades are never deleted. dry_run counts; the real run always
 * asks on the phone with the counts, and cannot be undone.
 */
private class FuturesLessonsForgetTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_lessons_forget"
    override val description =
        """
        Delete virtual trades (PAPER, EXPERIMENT; SHADOW only if listed in kinds) opened between from and to, together with
        their lessons, and/or single lessons by lesson_ids. Real trades and their history are never deleted. Use it for
        lessons that are wrong, e.g. those of virtual trades filled at once from 2026-12-01T19:58:00Z (22:58 Istanbul) until
        2026-12-05, when a virtual entry still filled without the price touching it. dry_run=true only counts.
        Needs from/to or lesson_ids. Cannot be undone. Policy: always asks.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("from", "to", "kinds", "lesson_ids", "dry_run")
    override val inputSchema =
        schema(emptyList()) {
            str("from")
            str("to")
            strings("kinds")
            strings("lesson_ids")
            putJsonObject("dry_run") { put("type", "boolean") }
        }

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val unknown = args.keys - allowed
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown field(s): ${unknown.joinToString()}")
        val from = args.text("from")?.let(::time)
        val to = args.text("to")?.let { time(it) + if (it.length == 10) DAY_MS - 1 else 0 }
        val ids = args.list("lesson_ids").toSet()
        if (from == null && to == null && ids.isEmpty()) throw ToolArgumentException("give from/to or lesson_ids")
        val kinds =
            args.list("kinds").map { k ->
                Kind.entries.firstOrNull { it.name == k.uppercase(Locale.ROOT) && it in LessonPurge.ALLOWED_KINDS }
                    ?: throw ToolArgumentException("kinds may be PAPER, EXPERIMENT, SHADOW; real trades are never deleted")
            }.toSet().ifEmpty { LessonPurge.DEFAULT_KINDS }
        val contextId = f.client.contextId()
        val purge = withContext(Dispatchers.IO) { LessonPurge.plan(f.store.positions(), f.store.lessons(), contextId, from, to, kinds, ids) }
        val count = "${purge.positionIds.size} virtual trade(s) and ${purge.lessonIds.size} lesson(s)"
        if ((args["dry_run"] as? JsonPrimitive)?.booleanOrNull == true) return ToolResult("Would delete $count. Nothing was deleted.", Effect.NO_CHANGE)
        if (purge.positionIds.isEmpty() && purge.lessonIds.isEmpty()) return ToolResult("NO_CHANGE: nothing matches; nothing was deleted.", Effect.NO_CHANGE)
        val window = listOfNotNull(from?.let { "from ${FuturesReadModel.iso(it)}" }, to?.let { "to ${FuturesReadModel.iso(it)}" }).joinToString(" ")
        if (!ctx.requestApproval("Clavent: forget lessons", "Delete $count $window. Real trades stay. This cannot be undone.".replace("  ", " "))) {
            return ToolResult("The user declined; nothing was deleted.", Effect.NEEDS_USER)
        }
        withContext(Dispatchers.IO) {
            f.store.deleteLessons(purge.lessonIds)
            f.store.deletePositions(purge.positionIds)
        }
        val left = withContext(Dispatchers.IO) { f.store.lessons().count { it.id in purge.lessonIds } + f.store.positions().count { it.id in purge.positionIds } }
        return ToolResult(
            "Deleted $count.",
            Effect.CHANGED,
            verification = if (left == 0) Verification.VERIFIED else Verification.CONTRADICTED,
        )
    }

    override suspend fun run(args: JsonObject): ToolResult = throw UnsupportedOperationException()

    private fun JsonObject.list(name: String): List<String> = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()

    private fun time(s: String): Long =
        runCatching {
            if (s.length == 10) LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() else Instant.parse(s).toEpochMilli()
        }.getOrElse { throw ToolArgumentException("from/to must be an ISO date (2026-12-05) or time (2026-12-05T10:00:00Z)") }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
