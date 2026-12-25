package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import java.util.UUID

internal class FuturesNoteTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_note"
    override val description =
        """
        Add the closing lesson for a REAL, PAPER, EXPERIMENT or SHADOW position. Losses require why and lesson.
        summary is one short human sentence in the language the user speaks. gate_verdicts states, per gate rule
        that fired, its action (WARN, BLOCK or NONE) and your verdict (RIGHT, PARTIAL or WRONG); tags are still
        accepted and merged. The note is stored locally and the position is not requested again.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf("position_id", "what", "why", "lesson", "tags", "market_note", "setup", "summary", "gate_verdicts")
    override val inputSchema =
        schema(listOf("position_id", "what", "market_note")) {
            str("position_id")
            str("what")
            str("why")
            str("lesson")
            strings("tags")
            str("market_note")
            str("setup")
            str("summary")
            putJsonObject("gate_verdicts") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("rule") { put("type", "string") }
                        putJsonObject("action") { put("type", "string") }
                        putJsonObject("verdict") { put("type", "string") }
                    }
                    put(
                        "required",
                        buildJsonArray {
                            add(JsonPrimitive("rule"))
                            add(JsonPrimitive("action"))
                            add(JsonPrimitive("verdict"))
                        },
                    )
                    put("additionalProperties", false)
                }
            }
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val positionId = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val position =
            f.store.positions().firstOrNull {
                it.id == positionId && it.contextId == contextId
            } ?: return ToolResult("Position not found", Effect.FAILED)
        if (position.closedAt == null) return ToolResult("Position is still open", Effect.FAILED)
        if (!position.hasReviewableOutcome()) return ToolResult("Trade result is not reconciled yet", Effect.FAILED)
        val what = args.text("what", true)!!
        val why = args.text("why")
        val lesson = args.text("lesson")
        if ((position.pnl ?: 0.0) < 0.0 && (why.isNullOrBlank() || lesson.isNullOrBlank())) {
            throw ToolArgumentException("Loss notes require why and lesson")
        }
        val tags = args.stringList("tags")
        val saved =
            Lesson(
                id = "lesson-${UUID.randomUUID()}",
                tradeId = position.id,
                kind = position.kind,
                symbol = position.symbol,
                setup = position.setup ?: position.proposalId?.let { f.store.proposal(it)?.setup } ?: args.text("setup").orEmpty(),
                text = what,
                why = why.orEmpty(),
                tags = tags,
                createdAt = f.clock(),
                marketNote = args.text("market_note", true)!!,
                contextId = contextId,
                summary = args.text("summary")?.trim()?.takeIf { it.isNotEmpty() },
                gateVerdicts = GateVerdicts.merge(gateVerdicts(args), tags),
            )
        f.store.saveLesson(saved)
        f.store.markNoted(position.id)
        return ToolResult("lesson=${saved.id} position=$positionId", Effect.CHANGED)
    }

    /** Structured gate judgements: [{rule, action WARN|BLOCK|NONE, verdict RIGHT|PARTIAL|WRONG}]. */
    private fun gateVerdicts(args: JsonObject): List<GateVerdict> {
        val array = args["gate_verdicts"] ?: return emptyList()
        val items = array as? JsonArray ?: throw ToolArgumentException("gate_verdicts must be an array")
        return items.map { parseGateVerdict(it) }.distinctBy { it.rule }
    }

    private fun parseGateVerdict(element: JsonElement): GateVerdict {
        val obj = element as? JsonObject ?: throw ToolArgumentException("gate_verdicts entries must be objects")
        requireGateFields(obj)
        return GateVerdict(gateRule(obj), gateAction(obj), gateVerdictKind(obj))
    }

    private fun requireGateFields(obj: JsonObject) {
        val unknown = obj.keys - setOf("rule", "action", "verdict")
        if (unknown.isNotEmpty()) {
            throw ToolArgumentException("unknown gate_verdicts field(s): ${unknown.joinToString()}")
        }
    }

    private fun gateRule(obj: JsonObject): String =
        GateVerdicts.normalizeRule(obj.text("rule", true)!!)
            ?: throw ToolArgumentException("gate rule must look like R2, L3 or H5")

    private fun gateAction(obj: JsonObject): GateAction =
        obj.text("action", true)!!.uppercase(Locale.ROOT).let {
            runCatching { GateAction.valueOf(it) }.getOrNull()
                ?: throw ToolArgumentException("gate action must be WARN, BLOCK or NONE")
        }

    private fun gateVerdictKind(obj: JsonObject): GateVerdictKind =
        when (obj.text("verdict", true)!!.uppercase(Locale.ROOT)) {
            "RIGHT", "CORRECT" -> GateVerdictKind.RIGHT
            "PARTIAL", "PARTIALLY_RIGHT", "PARTLY_RIGHT", "PARTIALLY" -> GateVerdictKind.PARTIAL
            "WRONG", "INCORRECT" -> GateVerdictKind.WRONG
            else -> throw ToolArgumentException("gate verdict must be RIGHT, PARTIAL or WRONG")
        }
}

internal class FuturesRuleProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_rule_propose"
    override val description =
        """
        Run the futures rules yourself (ADR-0079): a change is in force at once. The user gets a notice with your
        reason and can undo it with one tap, so write reason for them: one plain sentence in their language that
        names the local evidence. Read futures_lessons first; its settings block has the current values, who set
        them and what the trades did since.
        SETTING changes any futures setting: setting is R1, R2, R4, R6, R7A, R7B, R8B, R9_BREAKEVEN_ROI,
        R9_BREAKEVEN_PRICE_PCT, R9_PARTIAL_ROI, LEVERAGE, MARGIN_MODE (new_text cross|isolated), DAILY_TRADE_LIMIT,
        OPEN_POSITION_LIMIT (positions held at once, 1..10), LOSS_COUNT, LOSS_PAUSE_HOURS, SCAN_INTERVAL_MIN,
        PAPER_START, PAPER_ANALYSIS_LIMIT, DAILY_LOSS (percent of the day's start), DRAWDOWN (percent below the account's
        highest point) or LEVERAGE_CEILING (LEVERAGE never goes above it); new is the number. Risk per trade is R6. These
        limits are yours in both directions: tighten or widen them when the results, the market or the account call for it.
        THRESHOLD does the same for an R key and adds the matching experiment result when there is one.
        NEW_WARN adds a learned rule that warns (text, rule_json). PROMOTE lets it block and needs hits
        that surely lose: looked at when 30, 60 and 120 are closed, the whole range of their average below zero. The app does
        this by itself too. DEMOTE takes a BLOCK rule back to a warning and needs the gate
        scorecard to say DEMOTE_SUGGESTED. REMOVE deletes a learned rule that no longer helps. Built-in R/H rules
        have no PROMOTE, DEMOTE or REMOVE.
        Refused: values over a hard cap (leverage 125, R2, DAILY_LOSS and DRAWDOWN 100, open positions 10), a setting that changed within a day, and a change
        the user undid within 14 days. Set asked_by_user=true only when the user asked for this very change in the
        chat. Only the user controls keys, endpoints, the real/demo switch and automatic entry. Never loosen a rule to get a blocked proposal through in the same run.
        lessons_used lists the lesson ids the change relied on. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf(
            "kind", "text", "rule_json", "rule_id", "key", "new", "setting", "new_text", "reason", "lessons_used",
            "asked_by_user",
        )
    override val inputSchema =
        schema(listOf("kind")) {
            putJsonObject("kind") {
                put("type", "string")
                putJsonArray("enum") { KINDS.forEach { add(JsonPrimitive(it)) } }
            }
            putJsonObject("asked_by_user") { put("type", "boolean") }
            str("text")
            str("rule_json")
            str("rule_id")
            str("key")
            num("new")
            strings("lessons_used")
            str("setting")
            str("new_text")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        return when (args.text("kind", true)!!.uppercase(Locale.ROOT)) {
            "NEW_WARN" -> newWarn(args)
            "PROMOTE" -> promote(args)
            "DEMOTE" -> demote(args)
            "REMOVE" -> remove(args)
            "THRESHOLD", "SETTING" -> setting(args)
            else -> throw ToolArgumentException("kind must be one of " + KINDS.joinToString())
        }
    }

    private fun reason(args: JsonObject): String =
        args.text("reason")?.trim().orEmpty().takeIf { it.isNotEmpty() }
            ?: throw ToolArgumentException("reason is required: one sentence naming the local evidence")

    private fun askedByUser(args: JsonObject): Boolean = args.flag("asked_by_user")

    private suspend fun learned(
        args: JsonObject,
        mode: RuleMode? = null,
    ): LearnedRule? {
        val contextId = f.client.contextId()
        val ruleId = args.text("rule_id", true)!!
        return f.store.rules().firstOrNull { it.id == ruleId && it.contextId == contextId && (mode == null || it.mode == mode) }
    }

    private fun result(
        outcome: AgentRules.Outcome,
        done: (RuleChange) -> String,
    ): ToolResult =
        when (outcome) {
            is AgentRules.Outcome.Refused -> ToolResult("Refused: ${outcome.why}", Effect.FAILED)
            is AgentRules.Outcome.Done ->
                ToolResult("${done(outcome.change)}. In force now; the user was told and can undo it.", Effect.CHANGED)
        }

    private suspend fun demote(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args) ?: return ToolResult("Learned rule not found: $ruleId", Effect.FAILED)
        if (rule.mode != RuleMode.BLOCK) {
            return ToolResult("Only a learned BLOCK rule can go back to a warning: $ruleId is ${rule.mode}", Effect.FAILED)
        }
        // Verdicts from an earlier time as a blocker were already spent on that decision.
        val since = f.agentRules().ruleChangedAt(ruleId)
        val rows =
            GateScorecard.score(f.store.lessons().filter { it.contextId == rule.contextId && it.createdAt >= since })
                .filter { it.rule == ruleId }
        val right = rows.sumOf { it.rightAsBlock }
        val partial = rows.sumOf { it.partialAsBlock }
        val wrong = rows.sumOf { it.wrongAsBlock }
        if (GateScorecard.verdictFor(right, partial, wrong) != GateScoreVerdict.DEMOTE_SUGGESTED) {
            return ToolResult(
                "Demotion needs the rule wrong as a block in most cases over at least " +
                    "${GateScorecard.MIN_BLOCK_SAMPLE} block verdicts (now right=$right partial=$partial wrong=$wrong)",
                Effect.FAILED,
            )
        }
        val evidence = ChangeEvidence(trades = right + partial + wrong, wrongBlocks = wrong)
        val why = args.text("reason")?.trim().orEmpty()
        return result(
            f.agentRules().setMode(rule, RuleMode.WARN, why, evidence, args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=$ruleId only warns again" }
    }

    private suspend fun newWarn(args: JsonObject): ToolResult {
        val contextId = f.client.contextId()
        val json = args.text("rule_json", true)!!
        val cond = LearnedRules.validate(json).getOrElse { return ToolResult("Invalid learned rule: ${it.message}", Effect.FAILED) }
        return result(
            f.agentRules().add(args.text("text", true)!!, cond, contextId, args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=${it.ruleKey} mode=WARN" }
    }

    private suspend fun promote(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args, RuleMode.WARN) ?: return ToolResult("WARN rule not found: $ruleId", Effect.FAILED)
        val portfolio = f.paperResetAt()
        val since = f.agentRules().ruleChangedAt(ruleId)
        val hits =
            f.store.positions().filter {
                (it.kind == Kind.REAL || (it.kind == Kind.PAPER && it.portfolio == portfolio)) &&
                    it.contextId == rule.contextId && rule.id in it.triggeredRules && it.openedAt >= since
            }
        val decisions = Stats.decisions(hits)
        val evidence =
            Evidence.of(decisions)?.takeIf { it.high < 0.0 } ?: return ToolResult(
                "A ban needs hits that surely lose: they are looked at when ${Evidence.LOOKS.joinToString()} are closed, and the whole " +
                    "range of their average must be below zero. Now ${decisions.size} are in" +
                    (Evidence.atLook(decisions)?.let { ", between ${two(it.low)}R and ${two(it.high)}R" }.orEmpty()) +
                    ". Until then the rule only warns.",
                Effect.FAILED,
            )
        return result(
            f.agentRules().setMode(
                rule,
                RuleMode.BLOCK,
                args.text("reason")?.trim().orEmpty(),
                ChangeEvidence(evidence.trades, evidence.avg),
                args.stringList("lessons_used"),
                askedByUser(args),
            ),
        ) { "rule=$ruleId now blocks" }
    }

    private suspend fun remove(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args) ?: return ToolResult("Learned rule not found: $ruleId", Effect.FAILED)
        return result(
            f.agentRules().remove(rule, reason(args), args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=$ruleId removed" }
    }

    private fun parseSetting(args: JsonObject): FuturesSetting {
        val raw =
            args.text("setting") ?: args.text("key", true)!!
        val known = FuturesSetting.entries.joinToString { it.name }
        return FuturesSetting.fromName(raw)
            ?: throw ToolArgumentException("unknown setting: $raw; use one of $known")
    }

    private suspend fun setting(args: JsonObject): ToolResult {
        val setting = parseSetting(args)
        val raw =
            if (setting.kind == FuturesSetting.Kind.TEXT) {
                args.text("new_text") ?: throw ToolArgumentException("new_text is required for $setting")
            } else {
                FuturesSetting.canonicalNumber(args.requiredNumber("new"))
            }
        val experiment =
            setting.ruleKey?.let { key -> experimentEvidence(f.client.contextId(), key, raw.toDouble()) }
        val why = if (experiment == null) reason(args) else args.text("reason")?.trim().orEmpty()
        val outcome =
            f.agentRules().set(
                setting,
                raw,
                why,
                experiment,
                args.stringList("lessons_used"),
                askedByUser(args),
            )
        return result(outcome) { "${setting.name} ${it.oldText ?: it.old} -> ${it.newText ?: it.new}" }
    }

    /** The first trial that surely did better at [new] than its matched normal trades; null when none did. */
    private fun experimentEvidence(
        contextId: String?,
        key: RuleKey,
        new: Double,
    ): ChangeEvidence? =
        Trials.of(f.ownTrades(contextId)) { f.agentRules().changedAt(FuturesSetting.fromRuleKey(it)) }
            .filter { it.key == key && it.value == new }
            .firstNotNullOfOrNull { it.verdict as? Verdict.Better }
            ?.let { ChangeEvidence(it.exp.trades, it.exp.avgR, it.normal.avgR) }

    private companion object {
        val KINDS = listOf("SETTING", "THRESHOLD", "NEW_WARN", "PROMOTE", "DEMOTE", "REMOVE")
    }
}

internal class FuturesLessonsTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_lessons"
    override val description =
        """
        Rank local lessons by symbol, setup, shared tags, age and REAL weight; include learned rules and separate
        REAL/PAPER/EXPERIMENT summaries. kind (REAL, PAPER, EXPERIMENT) keeps lessons of that trade kind only (a kind
        given in tags works too). Each lesson also carries its distilled summary, structured gate_verdicts, evidence
        (related trades, span days, confidence), usedCount and followUp. FollowUp covers later reconciled trades only,
        matching the account, symbol, side, setup, kind, experiment, gate status and portfolio. Zero comparableTrades
        means no data. Show the sample size and drawdown. Never infer that the lesson caused a result. The payload ends with
        gateScorecard (per rule and kind: right/partial/wrong as block and as warn, verdict GOOD, DEMOTE_SUGGESTED or
        NEED_DATA) and setupScorecard (n, winRate, avgR, expectancy USDT, lowSample). A DEMOTE_SUGGESTED learned BLOCK
        rule can go back to a warning through futures_rule_propose kind DEMOTE, listing the lessons relied on. settings
        has every futures setting you may change, with its value; settingChanges has the latest changes with who made
        them, why, whether the user undid them and how the trades opened since then did.
        missedOpportunities groups skipped, blocked and expired ideas by exact block combination over 30 days.
        Use replay_id alone with a recentIds proposal to test a 0.25R better limit over up to 1000 complete minutes.
        Both sides use fixed exits, current fees and simulated slippage, excluding funding. No live order.
        tradeMath gives the latest comparable setup per kind and side matching symbol/setup. Distances are sampled
        in initial risk units. Test winnerMaeP90R and medianMfeR as hypotheses only. Never size from quarterKelly.
        Read-only and runs directly.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("symbol", "setup", "tags", "kind", "limit", "replay_id")
    override val inputSchema =
        schema(emptyList()) {
            int("limit")
            str("replay_id")
            str("kind")
            str("symbol")
            str("setup")
            strings("tags")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        args.text("replay_id")?.let { id ->
            if (args.size != 1) throw ToolArgumentException("give replay_id alone")
            return f.client.withSnapshot { scoped, context ->
                val idea = f.store.proposal(id)?.takeIf { it.contextId == context && MissedOpportunities.eligible(it) }
                if (idea == null || f.store.positions(Kind.REAL).any { it.contextId == context && it.proposalId == id }) {
                    return@withSnapshot ToolResult("No declined proposal for this account", Effect.FAILED)
                }
                val rows = scoped.minuteKlines(idea.symbol, idea.createdAt / 60000 * 60000)
                val replay =
                    MissedOpportunities.compare(idea, rows, f.clock(), f.rules().feeRoundTrip)
                        ?: return@withSnapshot ToolResult("Complete minute history unavailable", Effect.FAILED)
                ToolResult(untrusted("fixed-exit-replay", Json.encodeToJsonElement(replay).toString()), Effect.NO_CHANGE)
            }
        }
        val symbol = args.text("symbol").orEmpty()
        val setup = args.text("setup").orEmpty()
        val contextId = f.client.contextId()
        // A6: the model asked for REAL lessons with tags:["REAL"], which matched no tag; a kind is a filter, not a tag.
        val tags = args.stringList("tags")
        val kindNames = Kind.entries.map { it.name }.toSet()
        val kinds =
            (listOfNotNull(args.text("kind")) + tags.filter { it.uppercase(Locale.ROOT) in kindNames })
                .map { name ->
                    Kind.entries.firstOrNull { it.name == name.uppercase(Locale.ROOT) }
                        ?: throw ToolArgumentException("kind must be one of " + kindNames.joinToString())
                }.toSet()
        val limit = (args.int("limit") ?: 5).coerceIn(1, 50)
        val allPositions = f.store.positions().filter { it.contextId == contextId }
        val allLessons = f.store.lessons().filter { it.contextId == contextId }
        val matching =
            allLessons.filter {
                (kinds.isEmpty() || it.kind in kinds) &&
                    (symbol.isEmpty() || it.symbol.equals(symbol, ignoreCase = true))
            }
        // REAL lessons first (2026-12-05: real losses fell outside the default five), then by relevance.
        val ranked =
            Lessons.rank(
                matching,
                symbol,
                setup,
                tags.filterNot { it.uppercase(Locale.ROOT) in kindNames }.toSet(),
                f.clock(),
                matching.size,
            ).sortedBy { if (it.kind == Kind.REAL) 0 else 1 }
        val lessons = ranked.take(limit)
        val noted = allLessons.map { it.tradeId }.toSet()
        val unnoted =
            allPositions.filter {
                it.hasReviewableOutcome() && it.id !in noted && (kinds.isEmpty() || it.kind in kinds)
            }.sortedWith(compareBy<Position> { if (it.kind == Kind.REAL) 0 else 1 }.thenByDescending { it.closedAt }).take(20)

        fun ruleHits(
            kind: Kind,
            ruleId: String,
        ): List<Position> = allPositions.filter { it.kind == kind && it.hasReviewableOutcome() && ruleId in it.triggeredRules }
        val changes = f.store.ruleChanges()
        val usage =
            LessonUsage.counts(
                f.store.proposals(Int.MAX_VALUE).filter { it.contextId == contextId },
                f.store.openCards().filter { it.contextId == contextId },
                changes,
            )
        val payload =
            buildJsonObject {
                if (kinds.isEmpty() || Kind.PAPER in kinds || Kind.SHADOW in kinds) {
                    val ideas =
                        f.store.proposals(Int.MAX_VALUE).filter {
                            (symbol.isBlank() || it.symbol.equals(symbol, true)) && (setup.isBlank() || it.setup.equals(setup, true))
                        }
                    val missed = MissedOpportunities.report(allPositions, ideas, contextId, f.clock(), f.paperResetAt())
                    put("missedOpportunities", Json.encodeToJsonElement(missed))
                }
                putJsonArray("lessons") {
                    lessons.forEach { lesson ->
                        add(
                            buildJsonObject {
                                put("id", lesson.id)
                                put("kind", lesson.kind.name)
                                put("symbol", lesson.symbol)
                                put("setup", lesson.setup)
                                put("text", lesson.text)
                                put("why", lesson.why)
                                put("summary", lesson.summary?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("displaySummary", lesson.displaySummary())
                                putJsonArray("gateVerdicts") {
                                    GateVerdicts.effective(lesson).forEach { verdict ->
                                        add(
                                            buildJsonObject {
                                                put("rule", verdict.rule)
                                                put("action", verdict.action.name)
                                                put("verdict", verdict.verdict.name)
                                            },
                                        )
                                    }
                                }
                                val evidence = Lessons.evidence(lesson, allPositions)
                                putJsonObject("evidence") {
                                    put("trades", evidence.trades)
                                    put("spanDays", evidence.spanDays)
                                    put("confidence", evidence.confidence.name)
                                }
                                val later = TradeReview.followUp(lesson, allPositions)
                                putJsonObject("followUp") {
                                    put("comparableTrades", later?.trades ?: 0)
                                    if (later != null) {
                                        put("avgR", later.avgR)
                                        put("pnlUSDT", later.pnl)
                                        put("maxDrawdownR", later.maxDrawdownR)
                                        put("winFraction", later.winRate)
                                    }
                                }
                                put("usedCount", usage[lesson.id] ?: 0)
                                put("createdAt", FuturesReadModel.iso(lesson.createdAt))
                                put("tradeId", lesson.tradeId)
                                put("marketNote", lesson.marketNote)
                                put("tags", JsonArray(lesson.tags.map { JsonPrimitive(it) }))
                            },
                        )
                    }
                }
                put("total", matching.size)
                put("returned", lessons.size)
                put("has_more", matching.size > lessons.size)
                put("filter_applied", symbol.isNotEmpty() || setup.isNotEmpty() || tags.isNotEmpty() || kinds.isNotEmpty())
                putJsonArray("unnoted") {
                    unnoted.forEach { p ->
                        add(
                            buildJsonObject {
                                put("position_id", p.id)
                                put("kind", p.kind.name)
                                put("symbol", p.symbol)
                                put("side", p.side.name)
                                put("closedAt", FuturesReadModel.iso(p.closedAt))
                                put("closeReason", FuturesReadModel.closeReason(p)?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("pnl_usdt", p.pnl?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("r_multiple", p.r?.let { JsonPrimitive(it) } ?: JsonNull)
                            },
                        )
                    }
                }
                val gate = FuturesReadModel.gateRules(f.rules())
                val learned = f.store.rules().filter { it.contextId == contextId || it.contextId == null }
                put("rules_missing", gate.isEmpty() && learned.isEmpty())
                putJsonArray("rules") {
                    gate.forEach { (id, text) ->
                        add(
                            buildJsonObject {
                                put("id", id)
                                put("mode", "GATE")
                                put("text", text)
                            },
                        )
                    }
                    f.store.rules().filter { it.contextId == contextId || it.contextId == null }.forEach { rule ->
                        add(
                            buildJsonObject {
                                put("id", rule.id)
                                put("mode", rule.mode.name)
                                put("text", rule.text)
                                putJsonObject("real") {
                                    put("trades", Stats.summary(ruleHits(Kind.REAL, rule.id)).trades)
                                }
                                putJsonObject("paper") {
                                    put("trades", Stats.summary(ruleHits(Kind.PAPER, rule.id)).trades)
                                }
                                putJsonObject("experiment") {
                                    put("trades", Stats.summary(ruleHits(Kind.EXPERIMENT, rule.id)).trades)
                                }
                            },
                        )
                    }
                }
                putJsonObject("settings") {
                    FuturesSetting.entries.forEach { setting ->
                        put(setting.name, setting.currentValue(f.rules(), f.scanIntervalMin(), f.paperStart().toInt(), f.paperLimit()))
                    }
                }
                putJsonArray("settingChanges") { settingChanges(changes, allPositions, contextId).forEach(::add) }
                val scoredKinds = kinds.ifEmpty { setOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT) }
                putJsonArray("tradeMath") {
                    val now = f.clock()
                    val selected =
                        allPositions.filter {
                            it.kind in scoredKinds && (symbol.isBlank() || it.symbol.equals(symbol, true)) &&
                                (setup.isBlank() || it.setup.orEmpty().trim().equals(setup.trim(), true))
                        }
                    selected.groupBy { it.kind to it.side }.values.forEach { group ->
                        TradeMath.latest(group, now)?.let { (anchor, report) ->
                            add(
                                buildJsonObject {
                                    put("kind", anchor.kind.name)
                                    put("symbol", anchor.symbol)
                                    put("side", anchor.side.name)
                                    put("setup", anchor.setup)
                                    put("portfolio", anchor.portfolio)
                                    put("ruleBlocked", anchor.ruleBlocked)
                                    put("experiment", Json.encodeToJsonElement(anchor.experiment))
                                    put("metrics", Json.encodeToJsonElement(report))
                                },
                            )
                        }
                    }
                }
                putJsonArray("gateScorecard") {
                    GateScorecard.score(allLessons.filter { it.kind in scoredKinds }).forEach { row ->
                        add(
                            buildJsonObject {
                                put("rule", row.rule)
                                put("kind", row.kind.name)
                                put("rightAsBlock", row.rightAsBlock)
                                put("partialAsBlock", row.partialAsBlock)
                                put("wrongAsBlock", row.wrongAsBlock)
                                put("rightAsWarn", row.rightAsWarn)
                                put("partialAsWarn", row.partialAsWarn)
                                put("wrongAsWarn", row.wrongAsWarn)
                                put("verdict", row.verdict.name)
                            },
                        )
                    }
                }
                putJsonArray("setupScorecard") {
                    scoredKinds.forEach { scoredKind ->
                        Stats.setupScorecard(allPositions, scoredKind).forEach { row ->
                            add(
                                buildJsonObject {
                                    put("kind", row.kind.name)
                                    put("setup", row.setup)
                                    put("trades", row.trades)
                                    put("winRate", row.winRate)
                                    put("avgR", row.avgR)
                                    put("expectancy", row.expectancy)
                                    put("lowSample", row.lowSample)
                                },
                            )
                        }
                    }
                }
            }
        return ToolResult(untrusted("futures-lessons", payload.toString()), Effect.NO_CHANGE)
    }

    /** The newest rule changes with their reason and what the trades did while each was in force. */
    private fun settingChanges(
        changes: List<RuleChange>,
        positions: List<Position>,
        contextId: String?,
    ): List<JsonObject> {
        val effects = AgentRules.effects(changes, positions, contextId)
        val undone = changes.mapNotNull { it.undoes }.toSet()
        return changes
            .filter { it.rule == null || it.rule.contextId == contextId }
            .take(SETTING_CHANGES)
            .map { change ->
                buildJsonObject {
                    put("what", FuturesSetting.fromHistory(change.key, change.ruleKey)?.name ?: change.key)
                    change.learned?.let { put("action", it.name) }
                    if (change.learned == null) {
                        put("old", change.oldText ?: change.old?.let(FuturesSetting.Companion::canonicalNumber).orEmpty())
                        put("new", change.newText ?: change.new?.let(FuturesSetting.Companion::canonicalNumber).orEmpty())
                    }
                    put("by", change.by.substringBefore(':'))
                    put("at", FuturesReadModel.iso(change.at))
                    put("reason", change.reason)
                    if (change.rejected) put("rejectedByUser", true)
                    if (change.id in undone) put("undoneByUser", true)
                    effects[change.id]?.let { effect ->
                        putJsonObject("since") {
                            put("trades", effect.trades)
                            put("avgR", effect.avgR)
                        }
                    }
                }
            }
    }

    private companion object {
        const val SETTING_CHANGES = 10
    }
}
