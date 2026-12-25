package dev.clavent.tools.screen

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-12-06: both approved actions report a changed screen to the card area; the app wires it to the approvals. */
class ScreenChangeWiringTest {
    private fun src(p: String) =
        File("../tools/src/main/java/dev/clavent/$p")
            .let { if (it.isFile) it else File("src/main/java/dev/clavent/$p") }.readText()

    @Test fun `tap and send both report the change`() {
        val tools = sourceText("../tools/src/main/java/dev/clavent/tools/screen/ScreenTools.kt")
        assertTrue(tools.contains("onScreenChanged: (ScreenChange) -> Unit = {}"))
        assertEquals(2, tools.split("onScreenChanged(ScreenChange(").size - 1)
        assertTrue(tools.contains("sending = false"))
        assertTrue(tools.contains("sending = true"))
    }

    @Test fun `the registry names the app and the service wires the approvals`() {
        val registry = src("mcp/ToolRegistry.kt")
        assertTrue(registry.contains("screenTools(context, session, agent) { onScreenChanged(it.copy(appLabel = apps.label(it.pkg))) }"))
        assertTrue(src("keepalive/KeepAliveService.kt").contains("onScreenChanged = app.approvals::screenChanged"))
    }
}
