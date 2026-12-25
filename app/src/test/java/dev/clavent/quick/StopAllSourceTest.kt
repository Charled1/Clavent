package dev.clavent.quick

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Tasarım 5 güven: "Hepsini durdur" asks first, from the notification and the bubble; the bubble never allows money/lock. */
class StopAllSourceTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test
    fun `the working notification's stop opens the confirmation`() {
        val n = src("quick/WorkingNotifier.kt")
        assertTrue(n.contains("StopAllActivity"))
        assertTrue(n.contains("R.string.stop_all_action"))
    }

    @Test
    fun `the confirmation stops everything only on Durdur`() {
        val a = src("quick/StopAllActivity.kt")
        assertTrue(a.contains("stopEverything()"))
        assertTrue(a.contains("R.string.stop_all_keep"))
    }

    @Test
    fun `the bubble offers stop all while working and sends money approvals to the app`() {
        val b = sourceText("src/main/java/dev/clavent/quick/Bubble.kt") + src("quick/BubbleWords.kt") + File("src/main/java/dev/clavent/bubble/BubblePanel.kt").readText()
        assertTrue(b.contains("StopAllActivity"))
        assertTrue(b.contains("needsBiometric"))
        assertTrue(b.contains("R.string.bubble_approve_in_app"))
    }

    @Test
    fun `the stop-all screen is not exported`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        val entry = m.substringAfter(".quick.StopAllActivity").substringBefore("/>")
        assertTrue(entry.contains("android:exported=\"false\""))
        assertFalse(entry.contains("intent-filter"))
    }
}
