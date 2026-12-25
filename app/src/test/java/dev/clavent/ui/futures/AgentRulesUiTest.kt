package dev.clavent.ui.futures

import dev.clavent.futures.Card
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.LearnedAction
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleKey
import dev.clavent.futures.Summary
import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.Locale

/** UI mapping of the agent-run rules: values, who/when lines, old cards still waiting and the decisions list. */
class AgentRulesUiTest {
    private val tr = Locale.forLanguageTag("tr")
    private val at = Instant.parse("2026-12-14T18:10:00Z").toEpochMilli() // 21:10 in Istanbul

    private fun change(
        key: String,
        old: Double?,
        new: Double?,
        by: String,
    ) = RuleChange(at, key, old, new, by, "settings")

    @Test fun ruleValuesUseLocaleAndUnits() {
        assertEquals("%5", ruleValueText(FuturesSetting.R6, "5", tr))
        assertEquals("5%", ruleValueText(FuturesSetting.R6, "5", Locale.ENGLISH))
        assertEquals("2,5", ruleValueText(FuturesSetting.R8B, "2.5", tr))
        assertEquals("1,5", ruleValueText(FuturesSetting.R8B, "1.5", tr))
        assertEquals("‰2", ruleValueText(FuturesSetting.R7A, "0.002", tr))
        assertEquals("‰2,5", ruleValueText(FuturesSetting.R7A, "0.0025", tr))
        assertEquals("×1,2", ruleValueText(FuturesSetting.R7B, "1.2", tr))
        assertEquals("10×", ruleValueText(FuturesSetting.LEVERAGE, "10", tr))
        assertEquals("cross", ruleValueText(FuturesSetting.MARGIN_MODE, "cross", tr))
    }

    @Test fun percentValuesCarryThePercentSign() {
        assertEquals("%100", ruleValueText(FuturesSetting.R2, "100", tr))
        assertEquals("100%", ruleValueText(FuturesSetting.R2, "100", Locale.ENGLISH))
        assertEquals("%15", ruleValueText(FuturesSetting.R9_BREAKEVEN_ROI, "15", tr))
    }

    @Test fun whoLineComesFromTheChangeThatSetTheCurrentValue() {
        val agent = change("R8b", 2.5, 1.5, "agent").copy(ruleKey = "R8B", approval = "biometric")
        val rejected =
            change("R8b", 1.5, 1.2, "agent").copy(
                ruleKey = "R8B",
                approval = "biometric",
                rejected = true,
                at = at + 1000,
            )
        val older = change("R8b", 3.0, 2.5, "user").copy(ruleKey = "R8B")
        val changes = listOf(rejected, agent, older)
        assertEquals(agent, lastChangeFor(FuturesSetting.R8B, "1.5", changes))
        assertEquals(WhoKind.AGENT_APPROVED, whoKindOf(agent))
        assertEquals(WhoKind.AGENT, whoKindOf(agent.copy(approval = null)))
        assertEquals(WhoKind.USER, whoKindOf(older))
        assertNull(lastChangeFor(FuturesSetting.R8B, "9", changes))
        assertEquals(WhoKind.DEFAULT, whoKindOf(null))
    }

    @Test fun recordsFromBeforeSayWhatHappenedToALearnedRule() {
        val deleted = RuleChange(at, "learnedRule:L1", null, null, "user:biometric", "delete learned rule", ruleKey = "L1")
        assertEquals(LearnedAction.REMOVED, learnedActionOf(deleted))
        assertEquals(LearnedAction.TO_WARN, learnedActionOf(deleted.copy(reason = "demote learned rule to warning")))
        assertNull(learnedActionOf(change("leverage", 5.0, 10.0, "agent")))
    }

    @Test fun historyDateUsesTheDayMonthClockInLocale() {
        assertEquals("14 Ara 21:10", historyDateText(at, tr))
        assertTrue(historyDateText(at, Locale.ENGLISH).contains("21:10"))
    }

    @Test fun pendingCardsAreOnlyTheActiveContextSettingsCards() {
        val setting =
            Card.SettingChange("a", FuturesSetting.LEVERAGE, "5", "10", contextId = "ctx")
        val other =
            Card.SettingChange("b", FuturesSetting.LEVERAGE, "5", "8", contextId = "elsewhere")
        val threshold =
            Card.Threshold(
                "c",
                RuleKey.R8B,
                2.5,
                1.5,
                Summary(30, 0.5, 0.4, 1.0, 3.0),
                Summary(30, 0.5, 0.2, 1.0, 1.0),
                contextId = "ctx",
            )
        val promote = Card.Promote("d", "L1", threshold.exp, contextId = "ctx")
        assertEquals(listOf(setting, threshold), pendingSettingCards(listOf(setting, other, threshold, promote), "ctx"))
        assertTrue(pendingSettingCards(emptyList(), "ctx").isEmpty())
    }

    @Test fun settingsPageShowsTheAgentManagedLayout() {
        val src = sourceText("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt")
        listOf(
            "futures_agent_banner",
            "futures_pending_title",
            "futures_active_rules",
            "futures_fixed_limits",
            "rule_history_title",
            "RuleChangeRow(",
            "futures_advanced_edit",
            "futures_day_start_now",
            "CpIcons.Fingerprint",
            "applySettingCard(",
            "rejectSettingCard(",
        ).forEach { assertTrue(it, src.contains(it)) }
        assertTrue(src.contains("ConfirmGate.confirm") || src.contains("applySettingCard("))
        assertTrue(src.contains("R.string.futures_day_start_now"))
    }

    @Test fun noBaselineJargonOnTheSettingsPage() {
        val src = sourceText("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt")
        assertTrue(src.contains("baseline").not())
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            listOf(
                "futures_agent_banner", "futures_pending_title", "futures_reject", "futures_active_rules",
                "futures_fixed_limits", "futures_cap_leverage", "futures_cap_r2", "futures_cap_h3",
                "futures_cap_h4", "futures_cap_margin_modes", "futures_cap_floors",
                "futures_cap_real_order_approval", "futures_day_start_now",
                "futures_day_start_status_title", "futures_day_start_today_saved", "futures_advanced_edit",
                "futures_evidence_chip", "futures_evidence_trades", "futures_evidence_experiment",
                "futures_rule_by_agent_approved", "futures_rule_by_user", "futures_rule_by_default",
                "rule_group_entry_short", "rule_group_stop_target_short", "rule_group_risk_short",
                "rule_group_limits_short",
            ).forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
