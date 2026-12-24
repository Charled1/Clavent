package dev.clavent.quick

import dev.clavent.R
import dev.clavent.chat.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-11-28-working-island-design §1: what the "Clavent is working" notification says. */
class WorkingLineTest {
    @Test fun `nothing to show when Orion is idle`() {
        assertNull(workingLine(busy = false, status = null, steps = null, waiting = false))
    }

    @Test fun `a running tool shows its label even outside a chat turn`() {
        assertEquals(WorkingLine(WorkingLine.Kind.STATUS, "Ekranı okuyor", null), workingLine(false, "Ekranı okuyor", null, false))
    }

    @Test fun `waiting for approval wins over the tool label`() {
        assertEquals(WorkingLine.Kind.WAITING, workingLine(true, "Dokunuyor", null, true)?.kind)
    }

    @Test fun `paused wins over everything and shows even when idle`() {
        assertEquals(WorkingLine.Kind.PAUSED, workingLine(true, "Dokunuyor", null, true, paused = true)?.kind)
        assertEquals(WorkingLine(WorkingLine.Kind.PAUSED, null, null), workingLine(false, null, null, false, paused = true))
    }

    @Test fun `paused text`() {
        assertEquals("Duraklatıldı", workingText(WorkingLine(WorkingLine.Kind.PAUSED, null, null)) { id, _ -> if (id == R.string.working_paused) "Duraklatıldı" else error("$id") })
    }

    @Test fun `a busy turn without a tool is thinking`() {
        assertEquals(WorkingLine(WorkingLine.Kind.THINKING, null, null), workingLine(true, null, null, false))
    }

    @Test fun `steps follow the bubble counter rule`() {
        assertEquals(2 to 5, workingLine(true, null, StreamEvent.Steps(1, 5), false)?.step)
        assertNull(workingLine(true, null, StreamEvent.Steps(0, 1), false)?.step)
    }

    @Test fun `text puts the step before the status`() {
        val res = { id: Int, args: List<Any> ->
            when (id) {
                R.string.bubble_step -> "${args[0]}/${args[1]} · ${args[2]}"
                R.string.bubble_status -> "${args[0]}…"
                R.string.bubble_thinking -> "Düşünüyor…"
                R.string.working_waiting -> "Onayını bekliyor"
                else -> error("unexpected $id")
            }
        }
        assertEquals("2/5 · Ekranı okuyor…", workingText(WorkingLine(WorkingLine.Kind.STATUS, "Ekranı okuyor", 2 to 5), res))
        assertEquals("Düşünüyor…", workingText(WorkingLine(WorkingLine.Kind.THINKING, null, null), res))
        assertEquals("Onayını bekliyor", workingText(WorkingLine(WorkingLine.Kind.WAITING, null, null), res))
    }

    @Test fun `the status bar chip is the step count only`() {
        assertEquals("2/5", workingChip(WorkingLine(WorkingLine.Kind.STATUS, "Dokunuyor: Ali", 2 to 5)))
        assertNull(workingChip(WorkingLine(WorkingLine.Kind.STATUS, "Dokunuyor: Ali", null)))
    }

    @Test fun `strings exist in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_chat.xml").readText()
            listOf("working_channel", "working_title", "working_waiting", "working_public").forEach {
                assertTrue("$dir $it", xml.contains("name=\"$it\""))
            }
        }
    }

    @Test fun `the island permission is declared`() {
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("android.permission.POST_PROMOTED_NOTIFICATIONS"))
    }
}
