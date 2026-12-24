package dev.clavent.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source-level checks for the Stitch 26 voice conversation wiring (behaviour kept from the old screen). */
class VoiceModeSourceTest {
    private val screen = File("src/main/java/dev/clavent/assistant/VoiceModeScreen.kt").readText()
    private val stitch = File("src/main/java/dev/clavent/assistant/VoiceConversationStitch.kt").readText()
    private val cards = File("src/main/java/dev/clavent/assistant/VoiceConversationCards.kt").readText()

    @Test
    fun `the screen keeps the old voice behaviour wired`() {
        listOf(
            "VoiceConversationStitch(",
            "VoiceNarration.prefix(take.text)",
            "app.chat.stop()",
            "voice.finishListening()",
            "if (voice.state.value != VoiceState.LISTENING) stopListening = false",
            "bargeInNow(byVoice = true)",
            "VoiceFlow.heard(text)",
            "voice.onSpeechCut = null",
            "app.approvals.resolve(p.id, true, quietAfter, grantSpan = selectedGrantSpan)",
            "verified = true",
            "onClose()",
            "liveFrame(app, LIVE_WIDTH)",
            "voiceShowScreen",
            "ApprovalCountdown.remainingFraction",
        ).forEach { assertTrue("screen misses $it", screen.contains(it)) }
    }

    @Test
    fun `the approval card keeps every option of the old sheet`() {
        listOf(
            "R.string.approval_quiet",
            "R.string.grant_scope_once",
            "R.string.approval_fingerprint",
            "R.string.approve_allow",
            "onQuietChange",
            "onReject",
            "onApprove",
        ).forEach { assertTrue("cards miss $it", cards.contains(it)) }
        assertTrue(stitch.contains("VoiceGrantChipRow"))
        assertTrue(cards.contains("onRevokeGrant"))
        assertTrue(cards.contains("R.string.approval_details"))
    }

    @Test
    fun `the stitch labels its controls from strings`() {
        listOf(
            "R.string.voice_mic",
            "R.string.voice_close",
            "R.string.voice_type",
            "R.string.voice_mute_replies",
            "R.string.voice_unmute_replies",
            "R.string.voice_approval_waiting",
            "R.string.bg_live",
        ).forEach { assertTrue("stitch misses $it", stitch.contains(it) || cards.contains(it)) }
        assertFalse("wip hardcoded STT label is back", screen.contains("\"Türkçe ·"))
        assertFalse("wip dead speaking string is back", stitch.contains("voice_speaking"))
    }

    @Test
    fun `voice strings exist in both languages`() {
        val en = File("src/main/res/values/strings_chat.xml").readText()
        val tr = File("src/main/res/values-tr/strings_chat.xml").readText()
        listOf(
            "voice_approval_waiting",
            "voice_mute_replies",
            "voice_unmute_replies",
            "voice_stt_local",
            "voice_stt_remote",
            "voice_stt_label",
            "voice_listening",
            "voice_thinking",
            "voice_working",
            "voice_hushed",
            "voice_hush",
            "voice_type",
            "voice_mic",
            "voice_close",
            "voice_tap_to_talk",
            "voice_approval_yes",
            "voice_approval_no",
        ).forEach { k ->
            assertTrue("en $k", en.contains("name=\"$k\""))
            assertTrue("tr $k", tr.contains("name=\"$k\""))
        }
    }
}
