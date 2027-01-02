package dev.clavent.ui.chat

import dev.clavent.brain.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The dots beside the sentence say the same thing as the sentence. */
class WorkShapeTest {
    private fun of(
        tool: String,
        summary: String = "",
    ) = workShape(WorkHead.Doing(StepVoice.of(tool, summary)))

    @Test fun `each kind of work has its own form`() {
        assertEquals(WorkShape.SEARCH, of("web_search"))
        assertEquals(WorkShape.READ, of("web_fetch"))
        assertEquals(WorkShape.READ, of("mcp__phone__notif_read"))
        assertEquals(WorkShape.READ, of("budget_status"))
        assertEquals(WorkShape.WRITE, of("budget_add"))
        assertEquals(WorkShape.WRITE, of("notif_reply"))
        assertEquals(WorkShape.PHONE, of("screen_tap", "text: Gönder"))
        assertEquals(WorkShape.PHONE, of("app_open", "package: com.whatsapp"))
        assertEquals(WorkShape.READ, of("screen_read"))
        assertEquals(WorkShape.THINK, of("bash", "command: python3 kes.py"))
        assertEquals("a tool nobody named", WorkShape.THINK, of("zzz"))
    }

    @Test fun `waiting for the user looks like nothing else`() {
        assertEquals(WorkShape.WAIT, workShape(WorkHead.Waiting))
        assertEquals(WorkShape.THINK, workShape(WorkHead.Thinking))
    }

    @Test fun `no dot leaves the picture at any moment, also halfway between two forms`() {
        assumeTrue("no brain library for this machine", Motion.nativeReady)
        val dots = DoubleArray(CLOUD_DOTS * 3)
        WorkShape.entries.forEach { shape ->
            for (tenth in 0..600) {
                val asked = doubleArrayOf(shape.ordinal.toDouble(), (tenth % 6).toDouble(), tenth % 11 / 10.0, tenth / 10.0)
                assertTrue("$shape $tenth", Motion.draw(Motion.Picture.CLOUD, asked, dots))
                repeat(CLOUD_DOTS) { i ->
                    assertTrue("$shape $i $tenth", dots[i * 3] in -1.0..1.0 && dots[i * 3 + 1] in -1.0..1.0 && dots[i * 3 + 2] in 0.0..1.0)
                }
            }
        }
    }
}
