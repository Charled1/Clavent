package dev.clavent.bubble

import android.view.Display
import dev.clavent.policy.ScreenPrivacyDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A8: a bubble look names the screen it read, and a do request waits out another job's screen lease. */
class ScreenSourceTest {
    private fun allow() =
        ScreenPrivacyDecision.Allow(
            text = "ekran metni",
            redactionCount = 0,
            hasPasswordField = false,
            financialApp = false,
        )

    @Test fun `background work is running when an app occupies the background display`() {
        assertTrue(bubbleBackgroundWorkRunning(occupied = true, displayId = 7))
        assertFalse(bubbleBackgroundWorkRunning(occupied = false, displayId = 7))
        assertFalse(bubbleBackgroundWorkRunning(occupied = true, displayId = Display.DEFAULT_DISPLAY))
        assertFalse(bubbleBackgroundWorkRunning(occupied = true, displayId = null))
        assertFalse(bubbleBackgroundWorkRunning(occupied = false, displayId = null))
    }

    @Test fun `the preview carries whether background work is running`() {
        val bg = buildScreenSendPreview("X", allow(), backgroundWorkRunning = true)
        assertTrue(bg.backgroundWorkRunning)
        val plain = buildScreenSendPreview("X", allow())
        assertFalse(plain.backgroundWorkRunning)
    }

    @Test fun `a held screen lease blocks the do preview as busy`() {
        val outcome = planScreenDo("X", "yap", allow(), busy = false, leaseHeld = true)
        assertEquals(ScreenDoOutcome.Busy, outcome)
    }

    @Test fun `without a lease holder the do preview still appears`() {
        val outcome = planScreenDo("X", "yap", allow(), busy = false, leaseHeld = false)
        assertTrue(outcome is ScreenDoOutcome.Preview)
    }

    @Test fun `the background note exists in both languages`() {
        listOf("values", "values-tr").forEach { values ->
            val xml = File("src/main/res/$values/strings_chat.xml").readText()
            val line = xml.lines().firstOrNull { it.contains("name=\"screen_preview_background_note\"") }
            assertTrue("missing screen_preview_background_note in $values", !line.isNullOrBlank())
        }
    }
}
