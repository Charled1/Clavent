package dev.clavent.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E4: the task editor picks instead of asking for typed formats (spec 2026-11-28-task-editor-design, "Düzenleyici"). */
class TaskEditorSourceTest {
    // The editor is TaskEditorPage plus its timeline sections; pickers and chips stay in AutomationScreen.
    private val dialog =
        File("src/main/java/dev/clavent/ui/TaskEditorPage.kt").readText() +
            File("src/main/java/dev/clavent/ui/TaskEditorTimeline.kt").readText() +
            File("src/main/java/dev/clavent/ui/TaskEditorSteps.kt").readText() +
            File("src/main/java/dev/clavent/ui/TaskEditorRunHistory.kt").readText()
    private val src = File("src/main/java/dev/clavent/ui/AutomationScreen.kt").readText() + dialog

    @Test
    fun `no typed time, date, package or tool list`() {
        listOf(
            "R.string.trig_time",
            "R.string.auto_date",
            "R.string.trig_package",
            "R.string.task_allowed_tools_hint",
            "R.string.trig_minutes",
        ).forEach { assertFalse(it, dialog.contains("label = { Text(stringResource($it))")) }
    }

    @Test
    fun `pickers, weekly, idle and time zone are there`() {
        listOf(
            "DatePicker(",
            "TimePicker(",
            "AppPicker(",
            "\"weekly\"",
            "idleOnly",
            "ZoneId.systemDefault()",
            "Schedule.intervalChoices",
        ).forEach { assertTrue(it, src.contains(it)) }
    }

    @Test
    fun `editor strings exist in both languages`() {
        val keys =
            listOf(
                "task_mode_run",
                "task_mode_remind",
                "trig_weekly",
                "task_idle_only",
                "task_idle_only_desc",
                "task_enabled",
                "task_time_zone",
                "task_pick_app",
                "task_any_app",
                "task_search_apps",
                "task_date",
                "task_time",
                "task_interval",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings_auto.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
            val plurals = File("src/main/res/$d/plurals.xml").readText()
            listOf("interval_minutes", "interval_hours").forEach { assertTrue("$d: $it", plurals.contains("name=\"$it\"")) }
        }
    }
}
