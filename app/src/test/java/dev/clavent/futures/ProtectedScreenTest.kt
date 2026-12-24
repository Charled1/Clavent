package dev.clavent.futures

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProtectedScreenTest {
    @Test fun `a futures screen left in the background no longer blocks screen control`() {
        val hold = ProtectedScreen.Hold()
        hold.visible(true)
        assertTrue(ProtectedScreen.isOpen())
        // Home button: the screen stays composed but is not visible.
        hold.visible(false)
        assertFalse(ProtectedScreen.isOpen())
        hold.visible(true)
        hold.visible(true)
        assertTrue(ProtectedScreen.isOpen())
        hold.visible(false)
        hold.visible(false)
        assertFalse(ProtectedScreen.isOpen())
    }

    @Test fun `futures screens protect only while they are on screen`() {
        for (f in listOf("FuturesScreen.kt", "FuturesSettingsSection.kt")) {
            val src = File("src/main/java/dev/clavent/ui/futures/$f").readText()
            assertTrue(f, src.contains("ProtectWhileVisible()"))
            assertFalse(f, src.contains("ProtectedScreen.enter()"))
        }
    }
}
