package dev.clavent.bubble

import dev.clavent.R
import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A7: the bubble look/do refuses on a locked phone; the refusal keeps its own label in both languages. */
class ScreenLookLockedTest {
    @Test fun `locked look is unverified when the keyguard is locked or the owner gate refuses`() {
        assertTrue(screenLookLocked(keyguardLocked = true, ownerGateRefuses = false))
        assertTrue(screenLookLocked(keyguardLocked = false, ownerGateRefuses = true))
        assertTrue(screenLookLocked(keyguardLocked = true, ownerGateRefuses = true))
        assertFalse(screenLookLocked(keyguardLocked = false, ownerGateRefuses = false))
    }

    @Test fun `the locked refusal maps to its label and to the do refusal`() {
        assertEquals(R.string.screen_look_locked_blocked, screenRefusalLabelRes(ScreenRefusal.LOCKED))
        assertEquals(ScreenDoRefusal.LOCKED, screenDoRefusal(ScreenRefusal.LOCKED))
    }

    @Test fun `a locked refusal never becomes a do preview`() {
        val outcome =
            planScreenDo(
                "WhatsApp",
                "yap",
                ScreenPrivacyDecision.Refuse(ScreenRefusal.LOCKED),
                busy = false,
            )
        assertEquals(ScreenDoOutcome.Refused(ScreenDoRefusal.LOCKED), outcome)
    }

    @Test fun `the locked strings exist in both languages`() {
        listOf("values", "values-tr").forEach { values ->
            val xml = File("src/main/res/$values/strings_chat.xml").readText()
            val line = xml.lines().firstOrNull { it.contains("name=\"screen_look_locked_blocked\"") }
            assertTrue("missing screen_look_locked_blocked in $values", !line.isNullOrBlank())
        }
    }
}
