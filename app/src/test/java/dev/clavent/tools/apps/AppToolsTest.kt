package dev.clavent.tools.apps

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G1 verified ORTA O-4: a successful background-screen launch must return even when the
 * accessibility service is off, instead of falling through and opening the same target
 * again on the user's screen. These tools need a real Context/AgentScreen, so the
 * return wiring is locked at source level (same approach as CockpitScreenTest).
 */
class AppToolsTest {
    private val source = File("../tools/src/main/java/dev/clavent/tools/apps/AppTools.kt").readText()

    @Test fun `browser_open returns after a successful background launch without accessibility`() {
        val afterDisplay = source.substringAfter("val displayId = agent.ensure()")
        val bg = afterDisplay.substringBefore("val before = service?.let { session.read(it) }")
        assertTrue(bg, bg.contains("return if (service != null)"))
        assertTrue(bg, bg.contains("Effect.CHANGED"))
        // The user-screen fallback still exists for a failed/unavailable background launch.
        assertTrue(source, source.contains("Opened the browser on your screen"))
        assertTrue(
            afterDisplay,
            afterDisplay.indexOf("return if (service != null)") <
                afterDisplay.indexOf(
                    "context.startActivity(browserIntent(context, uri, tab))",
                ),
        )
    }

    @Test fun `app_open returns after a successful background launch without accessibility`() {
        val bg =
            source
                .substringAfter("val ok =")
                .substringBefore("val intent =")
        assertTrue(bg, bg.contains("return if (service != null)"))
        assertTrue(bg, bg.contains("Effect.CHANGED"))
        assertTrue(bg, bg.contains("on the background screen"))
    }
}
