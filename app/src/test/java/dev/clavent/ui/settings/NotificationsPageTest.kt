package dev.clavent.ui.settings

import dev.clavent.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E3: one settings page owns the quiet hours; the old typed boxes on the Automation screen are gone. */
class NotificationsPageTest {
    @Test
    fun `notification page strings exist in both languages`() {
        val keys =
            listOf(
                "notify_all", "notify_on", "notify_off", "notify_group_task", "notify_group_other",
                "notify_system_note", "notify_quiet_scope", "notify_quiet_pick", "notify_desc_approvals", "notify_desc_tasks",
                "notify_desc_working", "notify_desc_reminders", "notify_desc_replies", "notify_desc_proactive",
                "notify_desc_suggestions", "notify_desc_futures", "notify_desc_invest",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
        }
    }

    @Test
    fun `quiet hours live on the page that says when it speaks up`() {
        val automation = File("src/main/java/dev/clavent/ui/AutomationScreen.kt").readText()
        assertFalse(automation.contains("quietFrom"))
        val page = File("src/main/java/dev/clavent/ui/settings/TellPage.kt").readText()
        assertTrue(page.contains("QuietHoursChoice(nights)"))
        val hours = File("src/main/java/dev/clavent/ui/settings/QuietNights.kt").readText()
        assertTrue(hours.contains("QuietHours.KEY_ENABLED"))
        assertTrue(hours.contains("StitchTimeDialog("))
        val stitch = File("src/main/java/dev/clavent/ui/settings/StitchComponents.kt").readText()
        assertTrue(stitch.contains("TimePicker(state)"))
        assertTrue(R.string.quiet_hours in SETTINGS_ITEMS.getValue(SettingsPage.TELL))
    }
}
