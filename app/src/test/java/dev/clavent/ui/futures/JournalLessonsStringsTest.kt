package dev.clavent.ui.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Günlük/Dersler redesign strings (57a/57b): every key exists in Turkish and English with the same placeholders. */
class JournalLessonsStringsTest {
    private val keys =
        listOf(
            "futures_journal_filter_paper",
            "futures_journal_filter_real",
            "futures_journal_filter_experiment",
            "futures_journal_period_30",
            "futures_journal_period_all",
            "futures_journal_summary_trades",
            "futures_journal_summary_win",
            "futures_journal_summary_avg_r",
            "futures_journal_summary_pnl",
            "futures_journal_open_section",
            "futures_journal_closed_section",
            "futures_journal_today",
            "futures_journal_yesterday",
            "futures_journal_entry_mark",
            "futures_journal_open_duration_hm",
            "futures_journal_open_duration_m",
            "futures_journal_expanded_setup",
            "futures_journal_expanded_levels",
            "futures_journal_expanded_rr",
            "futures_journal_expanded_gates",
            "futures_journal_lesson_link",
            "futures_journal_exit_tp",
            "futures_journal_exit_stop",
            "futures_journal_exit_manual",
            "futures_journal_exit_liquidated",
            "futures_lessons2_curve_title",
            "futures_lessons2_curve_usdt",
            "futures_lessons2_curve_r",
            "futures_lessons2_setups_title",
            "futures_lessons2_col_setup",
            "futures_lessons2_col_n",
            "futures_lessons2_col_win",
            "futures_lessons2_col_avg_r",
            "futures_lessons2_col_expectancy",
            "futures_lessons2_low_sample",
            "futures_lessons2_gates_title",
            "futures_lessons2_gate_block_right",
            "futures_lessons2_gate_no_block",
            "futures_lessons2_verdict_good",
            "futures_lessons2_verdict_demote",
            "futures_lessons2_verdict_need_data",
            "futures_lessons2_propose",
            "futures_lessons2_distilled_title",
            "futures_lessons2_evidence_prefix",
            "futures_lessons2_confidence",
            "futures_lessons2_conf_low",
            "futures_lessons2_conf_medium",
            "futures_lessons2_conf_high",
            "futures_lessons2_raw_notes",
            "futures_lessons2_distilled_empty",
            "futures_lessons2_curve_empty",
            "futures_lessons2_demote_prompt",
            "futures_rule_name_r1",
            "futures_rule_name_r2",
            "futures_rule_name_r4",
            "futures_rule_name_r5",
            "futures_rule_name_r6",
            "futures_rule_name_r7a",
            "futures_rule_name_r7b",
            "futures_rule_name_r8a",
            "futures_rule_name_r8b",
            "futures_rule_name_r9",
            "futures_rule_name_h1",
            "futures_rule_name_h2",
            "futures_rule_name_h3",
            "futures_rule_name_h4",
            "futures_rule_name_h5",
            "futures_rule_name_h6",
        )

    private val plurals = listOf("futures_lessons2_trades", "futures_lessons2_days", "futures_lessons2_used")

    private fun lines(dir: String): Map<String, String> =
        File("src/main/res/$dir/strings_cockpit.xml")
            .readLines()
            .associate { it.trim().substringAfter("name=\"", "").substringBefore("\"") to it }

    @Test fun `every journal and lessons string exists in both languages with matching placeholders`() {
        val en = lines("values")
        val tr = lines("values-tr")
        keys.forEach { key ->
            assertTrue("en $key", en.containsKey(key))
            assertTrue("tr $key", tr.containsKey(key))
            assertEquals(key, placeholders(en.getValue(key)), placeholders(tr.getValue(key)))
        }
        plurals.forEach { name ->
            assertTrue(
                "en plural $name",
                File("src/main/res/values/strings_cockpit.xml").readText()
                    .contains("<plurals name=\"$name\">"),
            )
            assertTrue(
                "tr plural $name",
                File("src/main/res/values-tr/strings_cockpit.xml").readText()
                    .contains("<plurals name=\"$name\">"),
            )
        }
    }

    private fun placeholders(line: String): List<String> {
        return Regex("""%\d+\$[sd]|%[sd]""").findAll(line).map { it.value }.sorted().toList()
    }
}
