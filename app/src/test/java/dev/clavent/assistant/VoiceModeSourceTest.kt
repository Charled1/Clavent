package dev.clavent.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The spoken chat keeps the old voice behaviour and draws with the parts every chat shares (design 15). */
class VoiceModeSourceTest {
    private val screen = File("src/main/java/dev/clavent/assistant/VoiceModeScreen.kt").readText()
    private val chat = File("src/main/java/dev/clavent/assistant/SpokenChat.kt").readText()

    @Test
    fun `the screen keeps the old voice behaviour wired`() {
        listOf(
            "VoiceNarration.prefix(take.text)",
            "app.chat.stop()",
            "voice.finishListening()",
            "if (voice.state.value != VoiceState.LISTENING) stopListening = false",
            "bargeInNow(byVoice = true)",
            "VoiceFlow.heard(text)",
            "voice.onSpeechCut = null",
            "onClose()",
            "liveFrame(app, LIVE_WIDTH)",
            "voiceShowScreen",
        ).forEach { assertTrue("screen misses $it", screen.contains(it)) }
    }

    @Test
    fun `it is the same chat, with the same approval card`() {
        listOf("ChatHead(", "SmallTalk(", "ThreadVoice(").forEach { assertTrue("chat misses $it", chat.contains(it)) }
        assertTrue(screen.contains("{ PendingApprovals(app.approvals) }"))
        assertFalse("a yes by tap goes through the shared card only", screen.contains("verified = true"))
        assertTrue("a locked phone shows no earlier talk", screen.contains("if (locked()) lockedRows(items) else items"))
    }

    @Test
    fun `voice strings exist in both languages`() {
        val en = File("src/main/res/values/strings_chat.xml").readText()
        val tr = File("src/main/res/values-tr/strings_chat.xml").readText()
        listOf(
            "voice_mute_replies",
            "voice_unmute_replies",
            "voice_listening",
            "voice_thinking",
            "voice_working",
            "voice_hushed",
            "voice_hush",
            "voice_type",
            "voice_mic",
            "voice_tap_to_talk",
            "voice_approval_yes",
            "voice_approval_no",
        ).forEach { k ->
            assertTrue("en $k", en.contains("name=\"$k\""))
            assertTrue("tr $k", tr.contains("name=\"$k\""))
        }
    }
}
