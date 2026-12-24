package dev.clavent.ui

import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import org.junit.Assert.assertEquals
import org.junit.Test

/** B.7: a "Save as task" draft arrives with a name, so the editor said "Edit" for a task that did not exist yet. */
class TaskDialogTitleTest {
    private val saved = AgentTask(name = "Hava", prompt = "p", trigger = Trigger("manual"))

    @Test
    fun `a draft not in the list is new even with a name`() {
        val draft = AgentTask(name = "Hava özeti", prompt = "p", trigger = Trigger("manual"))
        assertEquals(R.string.auto_new, taskDialogTitle(draft, listOf(saved)))
        assertEquals(R.string.auto_edit, taskDialogTitle(saved, listOf(saved)))
    }
}
