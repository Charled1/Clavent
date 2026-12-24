package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AssistRoleTest {
    @Test fun `held means Orion, otherwise the other assistant or none`() {
        assertEquals(AssistRole.State.CLAVENT, AssistRole.state(held = true, current = "dev.clavent"))
        assertEquals(AssistRole.State.OTHER, AssistRole.state(held = false, current = "com.google.android.googlequicksearchbox"))
        assertEquals(AssistRole.State.NONE, AssistRole.state(held = false, current = null))
        assertEquals(AssistRole.State.NONE, AssistRole.state(held = false, current = ""))
    }

    @Test fun `the current assistant is read from the secure setting`() {
        assertEquals("com.google.android.googlequicksearchbox", AssistRole.packageOf("com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService"))
        assertEquals(null, AssistRole.packageOf(null))
        assertEquals(null, AssistRole.packageOf(""))
    }
}
