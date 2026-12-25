package dev.clavent.ui

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The run-trace view: a full, opaque page with a back bar; counts come from resources, not a hardcoded " token". */
class TraceDialogTest {
    private val trace = File("src/main/java/dev/clavent/ui/TraceScreen.kt").readText()
    private val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")

    @Test fun `trace dialog fills the screen on an opaque surface`() {
        val dialog = chat.substringAfter("if (showTrace)").substringBefore("checklistDraft")
        assertTrue(dialog, "usePlatformDefaultWidth = false" in dialog)
        assertTrue(trace, "Surface(" in trace && "Cp.colors.bgBase" in trace)
        assertTrue(trace, "onClose" in trace)
    }

    @Test fun `token count is a plural resource`() {
        assertFalse(trace, "} token\"" in trace)
        assertFalse("raw step names", "step.kind" in trace)
        assertTrue(trace, "R.plurals.tokens" in trace)
    }
}
