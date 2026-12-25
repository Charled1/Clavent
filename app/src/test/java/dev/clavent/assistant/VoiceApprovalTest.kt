package dev.clavent.assistant

import dev.clavent.ui.ApprovalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Round 4: a card is answered by voice only with one whole word, only unlocked, never for money or lock. */
class VoiceApprovalTest {
    @Test fun `only the whole word counts`() {
        assertEquals(Spoken.YES, VoiceApproval.parse("Onaylıyorum."))
        assertEquals(Spoken.YES, VoiceApproval.parse(" gönder "))
        assertEquals(Spoken.NO, VoiceApproval.parse("Hayır!"))
        assertEquals(Spoken.NO, VoiceApproval.parse("gönderme"))
        assertEquals(Spoken.NO, VoiceApproval.parse("Vazgeç"))
        assertEquals(Spoken.UNCLEAR, VoiceApproval.parse("onaylıyorum ama önce bana oku"))
        assertEquals(Spoken.UNCLEAR, VoiceApproval.parse("evet"))
        assertEquals(Spoken.UNCLEAR, VoiceApproval.parse("tamam"))
        assertEquals(Spoken.UNCLEAR, VoiceApproval.parse(""))
    }

    @Test fun `yes allows a message card on an unlocked phone`() {
        assertEquals(Outcome.ALLOW, VoiceApproval.reply(ApprovalKind.MESSAGE, locked = false, Spoken.YES))
    }

    @Test fun `yes on a locked phone needs a tap`() {
        assertEquals(Outcome.NEEDS_UNLOCK, VoiceApproval.reply(ApprovalKind.MESSAGE, locked = true, Spoken.YES))
    }

    @Test fun `money and lock never pass by voice`() {
        assertEquals(Outcome.NEEDS_FINGER, VoiceApproval.reply(ApprovalKind.MONEY, locked = false, Spoken.YES))
        assertEquals(Outcome.NEEDS_FINGER, VoiceApproval.reply(ApprovalKind.LOCK, locked = false, Spoken.YES))
    }

    @Test fun `no always denies, unclear asks again`() {
        assertEquals(Outcome.DENY, VoiceApproval.reply(ApprovalKind.MONEY, locked = true, Spoken.NO))
        assertEquals(Outcome.ASK_AGAIN, VoiceApproval.reply(ApprovalKind.MESSAGE, locked = false, Spoken.UNCLEAR))
    }

    @Test fun `the question reads plain details and skips data`() {
        val q = VoiceApproval.question("Mesaj gönder · WhatsApp", "Ahmet: Yarın 10'da geliyorum")
        assertTrue(q.contains("Mesaj gönder · WhatsApp"))
        assertTrue(q.contains("Yarın 10'da geliyorum"))
        assertFalse(VoiceApproval.question("Komut", "{\"command\":\"rm\"}").contains("command"))
        assertTrue(VoiceApproval.question("x", "y".repeat(500)).length < 260)
    }

    @Test fun `the setting is on by default and sits on the talk page`() {
        val s = File("../settings/src/main/java/dev/clavent/settings/AppSettings.kt").readText()
        assertTrue(s.contains("prefs.getBoolean(\"voiceApproval\", true)"))
        assertTrue(File("src/main/java/dev/clavent/ui/settings/ConversationPage.kt").readText().contains("R.string.voice_approval_title"))
    }
}
