package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun `no dot leaves the picture at any moment`() {
        val out = FloatArray(3)
        WorkShape.entries.forEach { shape ->
            for (tenth in 0..600) {
                repeat(WorkForms.DOTS) { i ->
                    WorkForms.place(shape, i, tenth / 10f, out)
                    assertTrue("$shape $i $tenth ${out.toList()}", out[0] in -1f..1f && out[1] in -1f..1f && out[2] in 0f..1f)
                }
            }
        }
    }
}
