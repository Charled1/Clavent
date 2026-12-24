package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B.6: a task's own model ("haiku", a Claude Code leftover) is gone; every task runs on the model chosen in Settings.
 * Older tasks.json files that still carry the field load, and it is not written back.
 */
class TaskModelFieldTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `an old task with a model field loads and saves without it`() {
        File(tmp.root, "tasks.json").writeText(
            """[{"id":"a1","name":"Hava","prompt":"özetle","trigger":{"type":"manual"},"model":"haiku"}]""",
        )
        val store = TaskStore(tmp.root)
        val task = store.all().single()
        assertEquals("Hava", task.name)
        store.upsert(task.copy(name = "Hava özeti"))
        val written = File(tmp.root, "tasks.json").readText()
        assertFalse(written, written.contains("\"model\""))
        assertFalse(written, written.contains("haiku"))
        assertFalse("a task has no model of its own", AgentTask::class.java.declaredFields.any { it.name == "model" })
    }
}
