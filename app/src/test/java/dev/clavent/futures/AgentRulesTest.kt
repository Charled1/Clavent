package dev.clavent.futures

import dev.clavent.futures.FuturesSettingsTest.FakePrefs
import dev.clavent.futures.FuturesSettingsTest.FakeSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** ADR-0079: the agent's change is in force at once, told to the user, and one tap puts the old value back. */
class AgentRulesTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private var now = Instant.parse("2026-12-19T09:00:00Z").toEpochMilli()
    private val store = InMemoryFuturesStore()
    private val prefs = FakePrefs()
    private val settings = FuturesSettings(prefs, FakeSecrets(), store, clock = { now })
    private val told = mutableListOf<RuleChange>()
    private val undone = mutableListOf<RuleChange>()
    private val agent = AgentRules(settings, store, { now }, { told += it }, { undone += it })

    private fun set(
        setting: FuturesSetting,
        value: String,
        askedByUser: Boolean = false,
    ) = agent.set(setting, value, "Kanıt var.", askedByUser = askedByUser)

    private fun AgentRules.Outcome.change() = (this as AgentRules.Outcome.Done).change

    private fun AgentRules.Outcome.refusal() = (this as AgentRules.Outcome.Refused).why

    private fun rule(
        id: String = "L1",
        mode: RuleMode = RuleMode.WARN,
    ) = LearnedRule(id, "Gece kısa açma", Cond.SideIs(Side.SHORT), mode, null, now, "ctx").also(store::saveRule)

    private fun trade(
        id: String,
        openedAt: Long,
        r: Double,
        ruleBlocked: Boolean = false,
    ) = Position(
        id, Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 99.0, 101.0, openedAt, openedAt,
        closedAt = openedAt + hour, pnl = r, r = r, contextId = "ctx", ruleBlocked = ruleBlocked,
    )

    /** ADR-0131: "do not change this" on the risk agent's card. */
    @Test fun theUsersLockHoldsWhoeverAsks() {
        var locked = true
        val held = AgentRules(settings, store, { now }, locked = { locked })
        val before = settings.currentSettingValue(FuturesSetting.LEVERAGE)
        assertTrue(held.set(FuturesSetting.LEVERAGE, "4", "x", askedByUser = true).refusal().contains("locked"))
        val r = rule()
        assertTrue(held.setMode(r, RuleMode.BLOCK, "x", askedByUser = true) is AgentRules.Outcome.Refused)
        assertTrue(held.remove(r, "x", askedByUser = true) is AgentRules.Outcome.Refused)
        assertTrue(held.add("x", Cond.SideIs(Side.LONG), "ctx", askedByUser = true) is AgentRules.Outcome.Refused)
        assertEquals(before, settings.currentSettingValue(FuturesSetting.LEVERAGE))
        locked = false
        assertTrue(held.set(FuturesSetting.LEVERAGE, "4", "x") is AgentRules.Outcome.Done)
    }

    @Test fun everySettingTakesEffectAtOnceWithReasonAndNotice() {
        val wanted =
            mapOf(
                FuturesSetting.LEVERAGE to "10",
                FuturesSetting.R6 to "8",
                FuturesSetting.R8B to "1.5",
                FuturesSetting.MARGIN_MODE to "isolated",
                FuturesSetting.DAILY_TRADE_LIMIT to "3",
                FuturesSetting.LOSS_COUNT to "4",
                FuturesSetting.LOSS_PAUSE_HOURS to "6",
                FuturesSetting.SCAN_INTERVAL_MIN to "30",
                FuturesSetting.PAPER_START to "2000",
                FuturesSetting.PAPER_ANALYSIS_LIMIT to "36",
                FuturesSetting.OPEN_POSITION_LIMIT to "3",
                FuturesSetting.DAILY_LOSS to "7.5",
                FuturesSetting.DRAWDOWN to "25",
                FuturesSetting.LEVERAGE_CEILING to "15",
            )
        wanted.forEach { (setting, value) ->
            val change = set(setting, value).change()
            assertEquals(value, settings.currentSettingValue(setting))
            assertEquals("agent", change.by)
            assertNull(change.approval)
            assertEquals("Kanıt var.", change.reason)
            now += 1
        }
        assertEquals(wanted.size, told.size)
        assertEquals(wanted.size, store.ruleChanges().size)
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun theFourLossLimitsMoveBothWaysAndOneTapPutsThemBack() {
        val steps =
            mapOf(
                FuturesSetting.DAILY_LOSS to ("8" to "3"),
                FuturesSetting.DRAWDOWN to ("30" to "10"),
                FuturesSetting.R6 to ("4" to "0.5"),
                FuturesSetting.LEVERAGE_CEILING to ("20" to "4"),
            )
        for ((setting, way) in steps) {
            val start = settings.currentSettingValue(setting)
            val up = set(setting, way.first).change()
            assertEquals(way.first, settings.currentSettingValue(setting))
            assertEquals("agent" to "Kanıt var.", up.by to up.reason)
            assertNull("no card and no proof is asked for", up.approval)
            now += AgentRules.SETTLE_MS
            val down = set(setting, way.second).change()
            assertEquals(way.second, settings.currentSettingValue(setting))
            agent.undo(down.id).change()
            assertEquals(way.first, settings.currentSettingValue(setting))
            assertTrue("the user's undo holds", set(setting, way.second) is AgentRules.Outcome.Refused)
            assertEquals(start, FuturesSetting.canonicalNumber(store.ruleChanges().last { FuturesSetting.fromHistory(it.key, it.ruleKey) == setting }.old!!))
            now += 1
        }
        assertEquals("up and down, each told", 2 * steps.size, told.size)
        assertTrue(store.openCards().isEmpty())
    }

    @Test fun leverageStaysUnderItsCeiling() {
        assertTrue(set(FuturesSetting.LEVERAGE, "12").refusal().contains("LEVERAGE_CEILING"))
        val lower = set(FuturesSetting.LEVERAGE_CEILING, "3").change()
        assertEquals("held back at once", 3, settings.rules.value.leverage)
        agent.undo(lower.id)
        assertEquals("and back with the ceiling", 5, settings.rules.value.leverage)
        now += AgentRules.UNDO_HOLD_MS
        set(FuturesSetting.LEVERAGE_CEILING, "20").change()
        assertTrue(set(FuturesSetting.LEVERAGE, "12") is AgentRules.Outcome.Done)
    }

    @Test fun noAgentSettingReachesAutomaticEntry() {
        for (name in listOf("AUTO_ENTRY", "AUTOMATIC_ENTRY", "auto_entry_context", "AUTO", "ENTRY")) assertNull(FuturesSetting.fromName(name))
        FuturesSetting.entries.forEach { setting ->
            listOf("1", "2", "isolated", "true").forEach { agent.set(setting, it, "x", askedByUser = true) }
        }
        assertNull(settings.autoEntryContext.value)
        assertFalse(prefs.contains("auto_entry_context"))
    }

    @Test fun hardCapsAndNoChangeAreRefusedSilently() {
        assertTrue(set(FuturesSetting.LEVERAGE, "126").refusal().contains("125"))
        assertTrue(set(FuturesSetting.LEVERAGE, "5").refusal().contains("already"))
        assertEquals(5, settings.rules.value.leverage)
        assertTrue(told.isEmpty())
        assertTrue(store.ruleChanges().isEmpty())
    }

    @Test fun unreadableRulesStayBlockedUntilTheUserSavesThem() {
        prefs.edit().putString("rules", "{broken").apply()
        val broken = FuturesSettings(prefs, FakeSecrets(), store, clock = { now })
        val agent = AgentRules(broken, store, { now })
        assertTrue(agent.set(FuturesSetting.DAILY_TRADE_LIMIT, "2", "x") is AgentRules.Outcome.Refused)
        assertEquals(RuleSet.BLOCKED, broken.rules.value)
    }

    @Test fun oneTapPutsEverySettingBack() {
        val before = FuturesSetting.entries.associateWith { settings.currentSettingValue(it) }
        val changes =
            listOf(
                FuturesSetting.LEVERAGE to "9",
                FuturesSetting.MARGIN_MODE to "isolated",
                FuturesSetting.R9_BREAKEVEN_ROI to "10",
                FuturesSetting.LOSS_PAUSE_HOURS to "2",
                FuturesSetting.SCAN_INTERVAL_MIN to "15",
            ).map { (setting, value) -> set(setting, value).change().also { now += 1 } }
        changes.forEach { change ->
            assertTrue(agent.undoable(change))
            val back = agent.undo(change.id).change()
            assertEquals("user", back.by)
            assertEquals(change.id, back.undoes)
            assertFalse(agent.undoable(change))
            assertFalse(agent.undoable(back))
            now += 1
        }
        assertEquals(before, FuturesSetting.entries.associateWith { settings.currentSettingValue(it) })
        assertEquals(changes, undone)
        assertEquals("an undo is the user's own doing, not news", changes.size, told.size)
    }

    @Test fun anUndoNeverOverwritesALaterChange() {
        val first = set(FuturesSetting.LEVERAGE, "10").change()
        now += hour
        settings.setLeverage(7, true)
        assertFalse(agent.undoable(first))
        assertTrue(agent.undo(first.id) is AgentRules.Outcome.Refused)
        now += hour
        // Back at the same number by another road: the tap would still undo the wrong change.
        settings.setLeverage(10, true)
        assertFalse(agent.undoable(first))
        assertEquals(10, settings.rules.value.leverage)
    }

    @Test fun whatTheUserUndidStaysClosedInThatDirectionForTwoWeeks() {
        val change = set(FuturesSetting.LEVERAGE, "10").change()
        now += hour
        agent.undo(change.id)
        now += 2 * day
        assertTrue(set(FuturesSetting.LEVERAGE, "10").refusal().contains("undid"))
        assertTrue(set(FuturesSetting.LEVERAGE, "12") is AgentRules.Outcome.Refused)
        assertTrue("a smaller step is a new idea", set(FuturesSetting.LEVERAGE, "7") is AgentRules.Outcome.Done)
        now += 13 * day
        assertTrue(set(FuturesSetting.LEVERAGE, "10") is AgentRules.Outcome.Done)
    }

    @Test fun aSettingSettlesForADayBeforeTheAgentMovesItAgain() {
        set(FuturesSetting.R8B, "2")
        now += 5 * hour
        assertTrue(set(FuturesSetting.R8B, "1.5").refusal().contains("5 h ago"))
        assertTrue("another setting is free", set(FuturesSetting.R4, "2") is AgentRules.Outcome.Done)
        assertTrue("the user's word beats the wait", set(FuturesSetting.R8B, "1.5", askedByUser = true) is AgentRules.Outcome.Done)
        now += day
        assertTrue(set(FuturesSetting.R8B, "1.8") is AgentRules.Outcome.Done)
    }

    @Test fun theUsersRequestInChatReopensAnUndoneValue() {
        val change = set(FuturesSetting.MARGIN_MODE, "isolated").change()
        now += hour
        agent.undo(change.id)
        now += hour
        assertTrue(set(FuturesSetting.MARGIN_MODE, "isolated") is AgentRules.Outcome.Refused)
        assertTrue(set(FuturesSetting.MARGIN_MODE, "isolated", askedByUser = true) is AgentRules.Outcome.Done)
    }

    @Test fun oldApprovalCardsForTheSameSettingDisappear() {
        store.saveCard(Card.SettingChange("a", FuturesSetting.LEVERAGE, "5", "8", contextId = "ctx"))
        store.saveCard(Card.SettingChange("b", FuturesSetting.R4, "1.5", "2", contextId = "ctx"))
        set(FuturesSetting.LEVERAGE, "10")
        assertEquals(listOf("b"), store.openCards().map { it.id })
    }

    @Test fun learnedRulesAreAddedPromotedDemotedAndRemovedWithUndo() {
        val added = agent.add("Gece kısa açma", Cond.SideIs(Side.SHORT), "ctx").change()
        assertEquals(LearnedAction.ADDED, added.learned)
        assertEquals("L1", store.rules().single().id)
        assertTrue(agent.add("Aynısı", Cond.SideIs(Side.SHORT), "ctx").refusal().contains("L1"))
        now += hour
        val blocked = agent.setMode(store.rules().single(), RuleMode.BLOCK, "Kaybettirdi.").change()
        assertEquals(RuleMode.BLOCK, store.rules().single().mode)
        assertFalse("only the newest change can be undone", agent.undoable(added))
        now += hour
        assertEquals(LearnedAction.TO_WARN, agent.undo(blocked.id).change().learned)
        assertEquals(RuleMode.WARN, store.rules().single().mode)
        assertTrue(agent.wasUndone("L1", LearnedAction.TO_BLOCK))
        now += hour
        assertTrue(agent.setMode(store.rules().single(), RuleMode.BLOCK, "Yine.").refusal().contains("undid"))
        val removed = agent.remove(store.rules().single(), "İşe yaramıyor.").change()
        assertTrue(store.rules().isEmpty())
        now += hour
        agent.undo(removed.id)
        assertEquals("L1", store.rules().single().id)
    }

    @Test fun anUndoneRuleIsNotInventedAgainAndItsNumberIsNeverReused() {
        val added = agent.add("Gece kısa açma", Cond.SideIs(Side.SHORT), "ctx").change()
        now += hour
        agent.undo(added.id)
        assertTrue(store.rules().isEmpty())
        assertTrue(agent.add("Başka sözle", Cond.SideIs(Side.SHORT), "ctx").refusal().contains("threw this rule out"))
        agent.add("Uzun açma", Cond.SideIs(Side.LONG), "ctx")
        assertEquals("L2", store.rules().single().id)
    }

    @Test fun aRuleThatChangedMeanwhileIsNotOverwritten() {
        val stale = rule()
        store.saveRule(stale.copy(text = "Düzeltildi"))
        assertTrue(agent.setMode(stale, RuleMode.BLOCK, "x") is AgentRules.Outcome.Refused)
        assertEquals(RuleMode.WARN, store.rules().single().mode)
    }

    @Test fun effectsCountOnlyTradesTheRuleLetThroughWhileItWasInForce() {
        val first = set(FuturesSetting.R8B, "2").change()
        now += 2 * day
        val second = set(FuturesSetting.R8B, "1.5").change()
        val trades =
            listOf(
                trade("before", first.at - hour, 5.0),
                trade("a", first.at + hour, 1.0),
                trade("b", first.at + 2 * hour, -0.5),
                trade("blocked", first.at + 3 * hour, -9.0, ruleBlocked = true),
                trade("c", second.at + hour, -1.0),
            )
        val effects = AgentRules.effects(store.ruleChanges(), trades, "ctx")
        assertEquals(2, effects.getValue(first.id).trades)
        assertEquals(0.25, effects.getValue(first.id).avgR, 1e-9)
        assertEquals(1, effects.getValue(second.id).trades)
        assertTrue(AgentRules.effects(store.ruleChanges(), trades, "other").isEmpty())
    }
}
