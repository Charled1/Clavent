package dev.clavent.ui.settings

import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Privacy page (About > Privacy): the live settings snapshot the page shows. */
class PrivacyLogicTest {
    @Test fun `local defaults stay local`() {
        val status =
            privacyStatus(
                PrivacySnapshot(
                    screenMemoryOn = false,
                    screenLookPreviewOn = true,
                    modelProvider = "deepseek",
                    modelModel = "deepseek-chat",
                    picks = CapabilityPicks(),
                ),
            )
        assertEquals(false, status.screenMemoryOn)
        assertEquals(true, status.screenLookPreviewOn)
        assertEquals("deepseek · deepseek-chat", status.modelRoute)
        assertNull(status.speechToText)
        assertNull(status.textToSpeech)
        assertNull(status.embedding)
    }

    @Test fun `picked remote providers and toggles are reflected`() {
        val status =
            privacyStatus(
                PrivacySnapshot(
                    screenMemoryOn = true,
                    screenLookPreviewOn = false,
                    modelProvider = " openai ",
                    modelModel = " gpt-x ",
                    picks =
                        CapabilityPicks(
                            speechToText = CapabilityPick("prov-a", "whisper-1"),
                            textToSpeech = CapabilityPick(" ", "tts-1"),
                            embedding = CapabilityPick("prov-b", "text-embedding-3-small"),
                        ),
                ),
            )
        assertEquals(true, status.screenMemoryOn)
        assertEquals(false, status.screenLookPreviewOn)
        assertEquals("openai · gpt-x", status.modelRoute)
        assertEquals("prov-a · whisper-1", status.speechToText)
        assertNull("a blank provider must stay on the phone", status.textToSpeech)
        assertEquals("prov-b · text-embedding-3-small", status.embedding)
    }

    @Test fun `a blank model route stays blank`() {
        val status =
            privacyStatus(
                PrivacySnapshot(
                    screenMemoryOn = false,
                    screenLookPreviewOn = true,
                    modelProvider = " ",
                    modelModel = "",
                    picks = CapabilityPicks(),
                ),
            )
        assertEquals("", status.modelRoute)
        assertTrue(status.modelRoute.isBlank())
    }
}
