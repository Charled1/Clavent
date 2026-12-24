package dev.clavent.ui.futures

import dev.clavent.futures.RuleKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** H3: rules grouped under four questions, each with a plain name and explanation in both languages. */
class RuleGroupsTest {
    private val xml = listOf("values", "values-tr").associateWith { File("src/main/res/$it/strings.xml").readText() }

    private fun hasString(name: String) = xml.values.all { it.contains("name=\"$name\"") }

    @Test fun everyThresholdAppearsExactlyOnce() {
        val keys = RULE_GROUPS.flatMap { it.second }.filterIsInstance<RuleRow.Threshold>().map { it.key }
        assertEquals(RuleKey.entries.sorted(), keys.sorted())
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test fun fourGroupsInQuestionOrderWithTheOtherSettings() {
        assertEquals(listOf(RuleGroup.ENTRY, RuleGroup.STOP_TARGET, RuleGroup.RISK, RuleGroup.LIMITS), RULE_GROUPS.map { it.first })
        val rows = RULE_GROUPS.flatMap { it.second }
        listOf(RuleRow.Leverage, RuleRow.MarginMode, RuleRow.DailyLimit, RuleRow.LossPause).forEach { assertTrue(it in rows) }
    }

    @Test fun groupsRowsAndRuleNamesHaveTextsInBothLanguages() {
        RuleGroup.entries.forEach { assertTrue(it.name, hasString("rule_group_" + it.name.lowercase())) }
        RuleKey.entries.forEach { assertTrue(it.name, hasString("rule_desc_" + it.name.lowercase())) }
        listOf("leverage", "margin", "daily", "loss_pause").forEach { assertTrue(it, hasString("rule_desc_$it")) }
        RULE_IDS.forEach { id ->
            assertTrue(id, ruleNameRes(id) != null)
            assertTrue(id, hasString("rule_name_" + id.lowercase()))
        }
    }

    @Test fun unknownRuleIdHasNoName() {
        assertNull(ruleNameRes("L-42"))
    }
}
