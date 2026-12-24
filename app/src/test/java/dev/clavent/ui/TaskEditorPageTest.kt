package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The task editor is a full-screen 2.0 timeline page (stitch 23): trigger, condition, steps, recent runs. */
class TaskEditorPageTest {
    @Test fun theNameIsSuggestedFromTheRequest() {
        assertEquals("Her akşam 9'da WhatsApp", suggestTaskName("her akşam 9'da WhatsApp mesajlarımı özetle"))
        assertEquals("Hava durumunu söyle", suggestTaskName("  hava durumunu söyle. "))
        assertEquals("", suggestTaskName("   "))
        assertTrue(suggestTaskName("çokuzunbirkelimeçokuzunbirkelimeçokuzunbirkelime ve dahası").length <= 32)
    }

    private val page = File("src/main/java/dev/clavent/ui/TaskEditorPage.kt").readText()
    private val timeline =
        File("src/main/java/dev/clavent/ui/TaskEditorTimeline.kt").readText() +
            File("src/main/java/dev/clavent/ui/TaskEditorSteps.kt").readText() +
            File("src/main/java/dev/clavent/ui/TaskEditorRunHistory.kt").readText()

    @Test fun itIsAFullScreenTimelinePageWithTheScheduleAsASentence() {
        assertTrue(page.contains("usePlatformDefaultWidth = false"))
        assertTrue(timeline.contains("trigger.describe"))
        assertTrue(timeline.contains("R.string.task_advanced"))
        assertTrue(timeline.contains("R.string.task_section_trigger"))
        assertTrue(timeline.contains("R.string.task_section_condition"))
        assertTrue(timeline.contains("R.string.task_section_steps"))
        assertTrue(timeline.contains("R.string.task_section_recent"))
        assertTrue(page.contains("TriggerSection(state"))
        assertTrue(page.contains("ConditionSection(state"))
        assertTrue(page.contains("StepsSection(state"))
        assertTrue(page.contains("EditorBottomBar"))
    }

    @Test fun aNotificationTriggerIsMarkedAsUntrustedText() {
        assertTrue(timeline.contains("R.string.task_untrusted_text"))
        assertTrue(timeline.contains("R.string.task_untrusted_note"))
    }

    @Test fun recentRunsAreTonePlusStateWordNotColourAlone() {
        assertEquals(RunTone.OK, runToneOf(dev.clavent.automation.TaskRunState.SUCCEEDED))
        assertEquals(RunTone.FAILED, runToneOf(dev.clavent.automation.TaskRunState.FAILED))
        assertEquals(RunTone.WAITING, runToneOf(dev.clavent.automation.TaskRunState.RUNNING))
        assertEquals(RunTone.NEUTRAL, runToneOf(dev.clavent.automation.TaskRunState.CANCELLED))
        assertEquals(RunTone.OK, fallbackRunTone(true))
        assertEquals(RunTone.NEUTRAL, fallbackRunTone(null))
        assertTrue(timeline.contains("runStateLabelRes"))
    }

    @Test fun theAutomationScreenOpensThePageAndSavesThroughTheExistingStorePath() {
        val screen = File("src/main/java/dev/clavent/ui/AutomationScreen.kt").readText()
        assertTrue(screen.contains("TaskEditorPage("))
        assertTrue(screen.contains("recentRuns = runHistory.filter"))
        assertFalse(screen.contains("private fun TaskDialog("))
        // Saving still goes through the runner store's upsert, unchanged.
        assertTrue(screen.contains("app.tasks.upsert(it)"))
        assertTrue(page.contains("fun build(): AgentTask"))
        assertTrue(page.contains("initial.copy("))
    }

    @Test fun newTextsExistInBothLanguages() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_auto.xml").readText()
            listOf(
                "task_advanced", "task_name_suggested",
                "task_section_trigger", "task_section_condition", "task_section_steps", "task_section_recent",
                "task_untrusted_text", "task_untrusted_note", "task_run_today", "task_run_yesterday",
            ).forEach {
                assertTrue("$dir/$it", xml.contains("name=\"$it\""))
            }
        }
    }
}
