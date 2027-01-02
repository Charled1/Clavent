package dev.clavent.futures

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * ADR-0079: the agent runs the futures rules itself. A setting or learned rule it changes is in force at once; the
 * reason goes to the history, the app tells the user, and one tap puts the old value back. The bounds in
 * [FuturesSetting.validate] and the order gate hold for the agent as for anyone. Only the user can enable automatic entry.
 *
 * Two things keep the agent from fighting the user or itself: a change the user undid may not come back for
 * [UNDO_HOLD_MS], and a setting changed within [SETTLE_MS] stays, so there are results to judge it by. Both give way
 * when the user asks for the change in the chat.
 */
class AgentRules(
    private val settings: FuturesSettings,
    private val store: FuturesStore,
    private val clock: () -> Long,
    private val onChanged: (RuleChange) -> Unit = {},
    /** The user put a change back; gets the change that no longer holds. */
    private val onUndone: (RuleChange) -> Unit = {},
    /** The user locked the risk agent ("do not change this"): nothing moves, whoever asks, until the user unlocks it. */
    private val locked: () -> Boolean = { false },
) {
    sealed interface Outcome {
        data class Done(val change: RuleChange) : Outcome

        /** [why] is written for the agent; the screens have their own words. */
        data class Refused(val why: String) : Outcome
    }

    /** Puts [setting] at [value] now. */
    @Synchronized
    fun set(
        setting: FuturesSetting,
        value: String,
        reason: String,
        evidence: ChangeEvidence? = null,
        lessonsUsed: List<String> = emptyList(),
        askedByUser: Boolean = false,
    ): Outcome {
        if (locked()) return LOCKED
        val wanted = setting.validate(value).getOrElse { return Outcome.Refused(it.message.orEmpty()) }
        val current = settings.currentSettingValue(setting)
        val refusal =
            when {
                wanted == current -> "${setting.name} is already $current (no change)"
                settings.rulesUnreadable() ->
                    "the stored rules are unreadable; only the user can save them again in Settings > Futures"
                setting == FuturesSetting.LEVERAGE && wanted.toInt() > settings.rules.value.leverageCeiling ->
                    "leverage is held at the ceiling of ${settings.rules.value.leverageCeiling}; raise LEVERAGE_CEILING first"
                askedByUser -> null
                else -> hold(setting, wanted)
            }
        if (refusal != null) return Outcome.Refused(refusal)
        val meta = SettingsChangeMeta(by = AGENT, reason = reason, evidence = evidence, lessonsUsed = lessonsUsed)
        val change =
            settings.applySetting(setting, wanted, meta)
                ?: return Outcome.Refused("${setting.name} is already $wanted (no change)")
        dropCards {
            (it is Card.SettingChange && it.setting == setting) ||
                (it is Card.Threshold && it.key == setting.ruleKey)
        }
        return done(change)
    }

    /** Stores a new warning rule; only counted losing hits can make it block later. */
    @Synchronized
    fun add(
        text: String,
        cond: Cond,
        contextId: String?,
        lessonsUsed: List<String> = emptyList(),
        askedByUser: Boolean = false,
    ): Outcome {
        if (locked()) return LOCKED
        val rules = store.rules()
        rules.firstOrNull { it.contextId == contextId && it.cond == cond }?.let {
            return Outcome.Refused("${it.id} already has this condition")
        }
        val changes = store.ruleChanges()
        val thrownOut =
            changes.firstOrNull {
                it.learned == LearnedAction.REMOVED && it.by.startsWith(USER) &&
                    it.rule?.cond == cond && it.rule.contextId == contextId && clock() < it.at + UNDO_HOLD_MS
            }
        if (thrownOut != null && !askedByUser) {
            val until = day(thrownOut.at + UNDO_HOLD_MS)
            return Outcome.Refused("the user threw this rule out on ${day(thrownOut.at)}; leave it until $until. " + ASK)
        }
        // Ids are never reused: trades and lessons keep pointing at a rule after it is gone.
        val used = rules.map { it.id } + changes.mapNotNull { it.rule?.id ?: it.ruleKey }
        val next = (used.mapNotNull { it.removePrefix("L").toIntOrNull() }.maxOrNull() ?: 0) + 1
        val rule =
            LearnedRule(
                id = "L$next",
                text = text,
                cond = cond,
                mode = RuleMode.WARN,
                sourceTradeId = null,
                createdAt = clock(),
                contextId = contextId,
            )
        store.saveRule(rule)
        return done(record(rule, LearnedAction.ADDED, AGENT, reason = "", lessonsUsed = lessonsUsed))
    }

    /** Gives a learned rule the right to block, or takes it back. */
    @Synchronized
    fun setMode(
        rule: LearnedRule,
        mode: RuleMode,
        reason: String,
        evidence: ChangeEvidence? = null,
        lessonsUsed: List<String> = emptyList(),
        askedByUser: Boolean = false,
    ): Outcome {
        if (locked()) return LOCKED
        val action = if (mode == RuleMode.BLOCK) LearnedAction.TO_BLOCK else LearnedAction.TO_WARN
        val refusal =
            when {
                store.rules().none { it == rule } -> "${rule.id} changed or is gone; read futures_lessons again"
                rule.mode == mode -> "${rule.id} is already $mode (no change)"
                askedByUser -> null
                else -> learnedHold(rule.id, action)
            }
        if (refusal != null) return Outcome.Refused(refusal)
        store.saveRule(rule.copy(mode = mode))
        dropCards { (it is Card.Promote && it.ruleId == rule.id) || (it is Card.Demote && it.ruleId == rule.id) }
        return done(record(rule, action, AGENT, reason, evidence, lessonsUsed))
    }

    /** Removes a learned rule that no longer earns its place. */
    @Synchronized
    fun remove(
        rule: LearnedRule,
        reason: String,
        lessonsUsed: List<String> = emptyList(),
        askedByUser: Boolean = false,
    ): Outcome {
        if (locked()) return LOCKED
        val refusal =
            when {
                store.rules().none { it == rule } -> "${rule.id} changed or is gone; read futures_lessons again"
                askedByUser -> null
                else -> learnedHold(rule.id, LearnedAction.REMOVED)
            }
        if (refusal != null) return Outcome.Refused(refusal)
        store.deleteRule(rule.id)
        dropCards {
            (it is Card.Promote && it.ruleId == rule.id) || (it is Card.Demote && it.ruleId == rule.id) ||
                (it is Card.NewRule && it.ruleId == rule.id)
        }
        return done(record(rule, LearnedAction.REMOVED, AGENT, reason, null, lessonsUsed))
    }

    /** Puts back what [changeId] replaced, unless something else has changed it since. */
    @Synchronized
    fun undo(changeId: String): Outcome {
        val changes = store.ruleChanges()
        val change = changes.firstOrNull { it.id == changeId } ?: return Outcome.Refused("no such change")
        if (!undoable(change, changes)) return Outcome.Refused("the value has changed since")
        val rule = change.rule
        val back =
            if (change.learned != null && rule != null) {
                val action = undoLearned(change.learned, rule)
                record(rule, action, USER, reason = REVERT, undoes = change.id)
            } else {
                val setting = FuturesSetting.fromHistory(change.key, change.ruleKey)
                val old = change.oldText ?: change.old?.let(FuturesSetting.Companion::canonicalNumber)
                if (setting == null || old == null) return Outcome.Refused("this change cannot be undone")
                val meta = SettingsChangeMeta(by = USER, reason = REVERT, undoes = change.id)
                runCatching { settings.applySetting(setting, old, meta) }.getOrNull()
                    ?: return Outcome.Refused("the old value is no longer allowed")
            }
        onUndone(change)
        return Outcome.Done(back)
    }

    /** True when an undo of [change] would still put back exactly what it replaced. */
    fun undoable(
        change: RuleChange,
        changes: List<RuleChange> = store.ruleChanges(),
    ): Boolean {
        if (change.rejected || change.undoes != null) return false
        val rule = change.rule
        if (change.learned != null) {
            if (rule == null || changes.firstOrNull { it.learned != null && it.rule?.id == rule.id }?.id != change.id) return false
            val now = store.rules().firstOrNull { it.id == rule.id }
            return when (change.learned) {
                LearnedAction.ADDED -> now != null
                LearnedAction.TO_BLOCK -> now?.mode == RuleMode.BLOCK
                LearnedAction.TO_WARN -> now?.mode == RuleMode.WARN
                LearnedAction.REMOVED -> now == null
            }
        }
        val setting = FuturesSetting.fromHistory(change.key, change.ruleKey) ?: return false
        val set = change.newText ?: change.new?.let(FuturesSetting.Companion::canonicalNumber)
        return !settings.rulesUnreadable() && (change.old != null || change.oldText != null) &&
            last(setting, changes)?.id == change.id && set == settings.currentSettingValue(setting)
    }

    /** When [setting] last changed, by anyone; evidence older than this spoke about another value. */
    fun changedAt(setting: FuturesSetting): Long = last(setting, store.ruleChanges())?.at ?: 0L

    /** When the learned rule last changed its mode; hits before this already had their say. */
    fun ruleChangedAt(ruleId: String): Long = store.ruleChanges().firstOrNull { it.learned != null && it.rule?.id == ruleId }?.at ?: 0L

    /** True when the user ever undid this, so the learning loop leaves it alone for good. */
    fun wasUndone(setting: FuturesSetting): Boolean {
        val changes = store.ruleChanges()
        return changes.any { it.undoes != null && it.learned == null && FuturesSetting.fromHistory(it.key, it.ruleKey) == setting }
    }

    fun wasUndone(
        ruleId: String,
        action: LearnedAction,
    ): Boolean {
        val changes = store.ruleChanges()
        val undone = changes.mapNotNull { it.undoes }.toSet()
        return changes.any { it.learned == action && it.rule?.id == ruleId && it.id in undone }
    }

    private fun undoLearned(
        action: LearnedAction,
        rule: LearnedRule,
    ): LearnedAction =
        when (action) {
            LearnedAction.ADDED -> LearnedAction.REMOVED.also { store.deleteRule(rule.id) }
            LearnedAction.TO_BLOCK -> LearnedAction.TO_WARN.also { store.saveRule(rule) }
            LearnedAction.TO_WARN -> LearnedAction.TO_BLOCK.also { store.saveRule(rule) }
            LearnedAction.REMOVED -> LearnedAction.ADDED.also { store.saveRule(rule) }
        }

    private fun last(
        setting: FuturesSetting,
        changes: List<RuleChange>,
    ): RuleChange? = changes.firstOrNull { !it.rejected && it.learned == null && FuturesSetting.fromHistory(it.key, it.ruleKey) == setting }

    private fun hold(
        setting: FuturesSetting,
        wanted: String,
    ): String? {
        val changes = store.ruleChanges()
        val undone = changes.mapNotNull { it.undoes }.toSet()
        val back =
            changes
                .filter { it.id in undone && FuturesSetting.fromHistory(it.key, it.ruleKey) == setting && reaches(it, wanted) }
                .firstNotNullOfOrNull { undoHold(it, changes) }
        if (back != null) return back
        val last = last(setting, changes) ?: return null
        val age = clock() - last.at
        // An undo is not a new value to be measured; only the direction it refused stays closed.
        if (last.undoes != null || age >= SETTLE_MS) return null
        return "${setting.name} changed ${age / HOUR_MS} h ago; let a day of results come in before changing it again. " + ASK
    }

    /** True when [wanted] goes at least as far as the value the user undid, in the same direction. */
    private fun reaches(
        undone: RuleChange,
        wanted: String,
    ): Boolean {
        val old = undone.old
        val new = undone.new
        val value = wanted.toDoubleOrNull()
        if (old == null || new == null || value == null) return undone.newText == wanted
        return if (new > old) value >= new else value <= new
    }

    private fun learnedHold(
        ruleId: String,
        action: LearnedAction,
    ): String? {
        val changes = store.ruleChanges()
        return changes
            .filter { it.learned == action && it.rule?.id == ruleId }
            .firstNotNullOfOrNull { undoHold(it, changes) }
    }

    /** Why [change] may not come back yet, or null when nobody undid it or the hold has passed. */
    private fun undoHold(
        change: RuleChange,
        changes: List<RuleChange>,
    ): String? {
        val undo = changes.firstOrNull { it.undoes == change.id } ?: return null
        val until = undo.at + UNDO_HOLD_MS
        if (clock() >= until) return null
        val what =
            change.learned?.let { "$it ${change.rule?.id}" }
                ?: "${change.key} ${change.oldText ?: change.old} -> ${change.newText ?: change.new}"
        return "the user undid $what on ${day(undo.at)}; leave it until ${day(until)}. " + ASK
    }

    private fun day(at: Long): String = DateTimeFormatter.ISO_LOCAL_DATE.format(Instant.ofEpochMilli(at).atZone(TradingDay.zone))

    private fun record(
        rule: LearnedRule,
        action: LearnedAction,
        by: String,
        reason: String,
        evidence: ChangeEvidence? = null,
        lessonsUsed: List<String> = emptyList(),
        undoes: String? = null,
    ): RuleChange {
        val change =
            RuleChange(
                at = clock(),
                key = "learnedRule:${rule.id}",
                old = null,
                new = null,
                by = by,
                reason = reason,
                id = UUID.randomUUID().toString(),
                ruleKey = rule.id,
                oldText = rule.text,
                newText = rule.text,
                learned = action,
                rule = rule,
                evidence = evidence,
                undoes = undoes,
                lessonsUsed = lessonsUsed,
            )
        store.appendRuleChange(change)
        return change
    }

    /** A card from before ADR-0079 that asks for what just happened has nothing left to ask. */
    private fun dropCards(matches: (Card) -> Boolean) {
        store.openCards().filter(matches).forEach { store.resolveCard(it.id, true) }
    }

    private fun done(change: RuleChange): Outcome {
        onChanged(change)
        return Outcome.Done(change)
    }

    companion object {
        const val AGENT = "agent"
        private const val USER = "user"
        private const val REVERT = "revert"
        private const val HOUR_MS = 3_600_000L

        /** How long a changed setting stays before the agent may change it again on its own. */
        const val SETTLE_MS = 24 * HOUR_MS

        /** How long a change the user undid stays closed to the agent. */
        const val UNDO_HOLD_MS = 14 * 24 * HOUR_MS
        private val LOCKED = Outcome.Refused("the user locked these settings (\"do not change this\"); only the user unlocks them")
        private const val ASK = "Only if the user asks for it in the chat, repeat with asked_by_user=true."

        /**
         * What the trades did while each change was in force: closed real and virtual trades the gate let through, opened
         * after the change and before the next one to the same rule. Changes with no such trade are left out.
         */
        fun effects(
            changes: List<RuleChange>,
            positions: List<Position>,
            contextId: String?,
        ): Map<String, Summary> {
            val trades = positions.filter { it.contextId == contextId && !it.ruleBlocked }
            return changes
                .filterNot { it.rejected }
                .groupBy { FuturesSetting.fromHistory(it.key, it.ruleKey)?.name ?: it.key }
                .values
                .flatMap { group ->
                    val ordered = group.sortedBy { it.at }
                    ordered.mapIndexed { index, change ->
                        val until = ordered.getOrNull(index + 1)?.at ?: Long.MAX_VALUE
                        change.id to Stats.combinedEvidence(trades.filter { it.openedAt >= change.at && it.openedAt < until })
                    }
                }.filter { (_, summary) -> summary.trades > 0 }
                .toMap()
        }
    }
}
