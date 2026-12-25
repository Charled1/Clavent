package dev.clavent.tools.screen

import android.view.Display
import dev.clavent.shizuku.ShizukuShell
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The user's rule for background work: an app that is what they are looking at stays on their screen
 * (the tools then work there); only apps they are NOT watching go to the background display.
 */
class AgentScreenUserSeesTest {
    private fun row(
        pkg: String,
        display: Int = Display.DEFAULT_DISPLAY,
        visible: Int = 1,
    ) = ShizukuShell.TaskRow(1, display, pkg, visible)

    @Test fun `the visible app on the user's screen is kept there`() {
        assertTrue(AgentScreen.userSeesApp("com.game", listOf(row("com.game"))))
    }

    @Test fun `an app behind the chat or already in the background is not`() {
        assertFalse(AgentScreen.userSeesApp("com.game", listOf(row("com.game", visible = 0))))
        assertFalse(AgentScreen.userSeesApp("com.game", listOf(row("com.game", display = 12))))
        assertFalse(AgentScreen.userSeesApp("com.game", emptyList()))
        assertFalse(AgentScreen.userSeesApp(null, listOf(row("com.game"))))
    }

    @Test fun `another app being visible does not count`() {
        assertFalse(AgentScreen.userSeesApp("com.other", listOf(row("com.game"))))
    }
}
