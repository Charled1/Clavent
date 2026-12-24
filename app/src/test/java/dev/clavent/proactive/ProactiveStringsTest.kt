package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every Proactive string exists in en and tr with the same placeholders (plan 2026-11-28-proactive Task 8). */
class ProactiveStringsTest {
    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([^"]+)">(.*?)</string>""")
            .findAll(listOf("proactive", "mind").joinToString("\n") { File("../proactive/src/main/res/$dir/strings_$it.xml").readText() })
            .associate { it.groupValues[1] to it.groupValues[2] }

    private fun placeholders(s: String) = Regex("""%\d\$[sd]""").findAll(s).map { it.value }.sorted().toList()

    @Test
    fun `en and tr have the same keys and placeholders`() {
        val en = strings("values")
        val tr = strings("values-tr")
        assertEquals(en.keys, tr.keys)
        en.forEach { (k, v) -> assertEquals(k, placeholders(v), placeholders(tr.getValue(k))) }
    }

    @Test
    fun `screen and settings strings exist`() {
        val en = strings("values")
        listOf(
            "proactive_empty", "proactive_open_chat", "proactive_dismiss", "proactive_mute", "proactive_today", "proactive_yesterday",
            "proactive_settings_link", "proactive_enabled", "proactive_cards", "proactive_source_campaigns",
            "proactive_source_budget", "proactive_campaigns_need_model", "proactive_watchers",
            "proactive_watch_trends", "proactive_watch_earnings", "proactive_earnings_from_portfolio", "proactive_earnings_none", "proactive_earnings_other_hint", "proactive_limit", "proactive_muted", "proactive_unmute",
            "proactive_history", "proactive_quiet_range", "proactive_skip",
            "proactive_relative_just_now", "proactive_relative_minutes", "proactive_relative_hours",
            "proactive_why_action", "proactive_why_title", "proactive_why_local_detector",
            "proactive_why_scheduled_task", "proactive_why_notified", "proactive_why_feed_only",
            "proactive_why_created",
        ).forEach { assertTrue(it, it in en) }
    }
}
