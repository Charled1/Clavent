package dev.clavent.bubble

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Screen assistant (Stitch 47): the look strip and both preview cards share the sheet styling from
 * ScreenAssistantStitch, while every safety path stays exactly as it was — the privacy gate, the
 * preview setting, the budgets and the counters live in the hosts, not in the styling.
 */
class ScreenAssistantStitchTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    private val stitch = src("bubble/ScreenAssistantStitch.kt")
    private val strip = src("bubble/BubbleLookStrip.kt")
    private val doCard = src("bubble/ScreenActionPreviewCard.kt")
    private val host = sourceText("src/main/java/dev/clavent/quick/Bubble.kt")
    private val activity = src("quick/QuickChatActivity.kt")

    @Test fun `shared sheet pieces exist and both preview cards use them`() {
        assertTrue(stitch.contains("internal fun ScreenSheetHandle("))
        assertTrue(stitch.contains("internal fun ScreenInsetText("))
        assertTrue(strip.contains("ScreenSendPreviewCard"))
        assertTrue(strip.contains("ScreenInsetText("))
        assertTrue(doCard.contains("ScreenInsetText("))
    }

    @Test fun `look strip keeps ask and do, and the note on asking before each step`() {
        assertTrue(strip.contains("R.string.bubble_look_what"))
        assertTrue(strip.contains("R.string.bubble_do_what"))
        assertTrue(strip.contains("R.string.bubble_do_hint"))
        assertTrue(strip.contains("R.string.bubble_do_note"))
    }

    @Test fun `preview setting, privacy gate and counters stay in the host`() {
        assertTrue(host.contains("screenLookShowPreview"))
        assertTrue(host.contains("ScreenPrivacy.decide"))
        assertTrue(host.contains("recordLookDecision"))
        assertTrue(host.contains("recordDoDecision"))
        assertTrue(activity.contains("ScreenSendPreviewCard("))
        assertTrue(activity.contains("ScreenActionPreviewCard("))
    }

    @Test fun `no screen content is logged or invented in the sheet styling`() {
        val all = stitch + strip + doCard
        assertFalse(all.contains("TODO"))
        assertFalse(all.contains("android.util.Log"))
        assertFalse(all.contains("priceCompare"))
        assertFalse(all.contains("₺"))
    }
}
