package dev.clavent.ui

import dev.clavent.automation.AgentTask
import dev.clavent.automation.R
import dev.clavent.automation.TaskStep
import dev.clavent.automation.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A job is said in one sentence; every start it can have is one of its words. */
class TaskEditorPageTest {
    @Test fun theNameIsSuggestedFromTheRequest() {
        assertEquals("Her akşam 9'da WhatsApp", suggestTaskName("her akşam 9'da WhatsApp mesajlarımı özetle"))
        assertEquals("Hava durumunu söyle", suggestTaskName("  hava durumunu söyle. "))
        assertEquals("", suggestTaskName("   "))
        assertTrue(suggestTaskName("çokuzunbirkelimeçokuzunbirkelimeçokuzunbirkelime ve dahası").length <= 32)
    }

    private fun state(trigger: Trigger = Trigger("daily", time = "08:00")) = TaskEditorState(AgentTask(id = "a", name = "İş", prompt = "Bak", trigger = trigger))

    @Test fun everyStartIsSavedAsItsOwnTrigger() {
        for (choice in JobWhen.entries) {
            val s = state().apply { startOn(choice) }
            assertEquals(choice, s.starts)
            assertEquals(choice.type, s.build().trigger.type)
            assertEquals(choice.event, s.build().trigger.eventKind)
        }
    }

    @Test fun chosenDaysAreTheUsersToChoose() {
        val s = state().apply { startOn(JobWhen.DAYS) }
        assertEquals(R.string.trigger_bad_days, s.error)
        assertFalse(s.canSave)
        s.days = listOf(7, 2)
        assertEquals(listOf(2, 7), s.build().trigger.days)
    }

    @Test fun aPlainReminderEndsWithItsMoment() {
        val s = state().apply { startOn(JobWhen.ONCE) }
        s.remindOnly = true
        assertTrue(s.build().remindOnly)
        s.startOn(JobWhen.EVERY_DAY)
        s.condition = "yağmur varsa"
        assertFalse(s.build().remindOnly)
        assertEquals("yağmur varsa", s.build().condition)
    }

    @Test fun anOpenedJobIsSavedAsItWas() {
        for (t in listOf(Trigger("notification", packageName = "a.b"), Trigger("event", eventKind = "notification", contains = "x"), Trigger("interval", minutes = 45), Trigger("manual"))) {
            val s = state(t)
            s.startOn(s.starts)
            assertEquals(s.initial, s.build())
        }
    }

    @Test fun aLongRequestKeepsItsBeginning() {
        assertEquals("hava nasıl", shortAsk(" hava\n nasıl. "))
        val cut = shortAsk("kelime ".repeat(40))
        assertTrue(cut.length <= 91 && cut.endsWith("kelime…"))
    }

    @Test fun aStepIsNamedByItsRequestUnlessItHasAName() {
        assertEquals("Hava nasıl", renamed(TaskStep("", ""), "hava nasıl").name)
        assertEquals("Fiyatı bul", renamed(TaskStep("Hava nasıl", "hava nasıl"), "fiyatı bul").name)
        assertEquals("Benim adım", renamed(TaskStep("Benim adım", "x"), "fiyatı bul").name)
    }
}
