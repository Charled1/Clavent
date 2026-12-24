package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskToolSelectionTest {
    @Test fun parsesBareMappedAndTaskTools() {
        assertEquals(
            listOf("bash", "mcp__phone__notif_reply", "task_create"),
            TaskToolSelection.parse(" bash, mcp__phone__notif_reply ; task_create\nbash "),
        )
    }

    @Test fun rejectsJunkAndRoundTrips() {
        assertEquals(listOf("read", "screen_tap"), TaskToolSelection.parse("read, bad tool, screen_tap, ../x"))
        assertEquals("read, screen_tap", TaskToolSelection.format(TaskToolSelection.parse("read, screen_tap")))
    }
}
