package dev.clavent.tools.screen

import dev.clavent.shizuku.ShizukuShell.TaskRow
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskEndPolicyTest {
    private val player = "com.video"
    private val background = TaskRow(21, 7, player, 1)
    private val phone = TaskRow(22, 0, player, 1)

    private fun plan(
        vararg rows: TaskRow,
        launched: Set<String> = setOf(player),
        handedOver: Int? = null,
        playing: Set<String> = setOf(player),
        display: Int? = 7,
    ) = TaskEndPolicy.toPause(display, rows.toList(), launched, handedOver, playing)

    @Test fun pausesOnlyTheAgentsOwnActivePlayer() {
        assertEquals(setOf(player), plan(background))
        assertEquals(emptySet<String>(), plan(background, playing = emptySet()))
        assertEquals(emptySet<String>(), plan(background, launched = emptySet()))
        assertEquals(emptySet<String>(), plan())
    }

    @Test fun userTasksAreNeverMovedOrPaused() {
        assertEquals(emptySet<String>(), plan(phone))
        assertEquals(emptySet<String>(), plan(phone, background))
        assertEquals(emptySet<String>(), plan(background, handedOver = 21))
        assertEquals(emptySet<String>(), plan(background, phone.copy(displayId = 4)))
    }

    @Test fun missingOrPrimaryDisplayIsNeverATarget() {
        assertEquals(emptySet<String>(), plan(phone, display = 0))
        assertEquals(emptySet<String>(), plan(background, display = null))
    }
}
