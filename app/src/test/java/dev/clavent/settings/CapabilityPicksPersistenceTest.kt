package dev.clavent.settings

import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ROADMAP 3b-3: the per-capability provider picks are Settings choices like the role routes — one
 * JSON pref, on-phone defaults (no pick) until the user chooses a provider.
 */
class CapabilityPicksPersistenceTest {
    private val stt = CapabilityPick("prov-a", "whisper-1")
    private val embedding = CapabilityPick("prov-b", "text-embedding-3-small")

    @Test fun `every capability is on-phone until the user picks a provider`() {
        val fresh = AppSettings(FuturesSettingsTest.FakePrefs())
        assertNull(fresh.capabilityPicks.value.pick(Capability.SPEECH_TO_TEXT))
        assertNull(fresh.capabilityPicks.value.pick(Capability.TEXT_TO_SPEECH))
        assertNull(fresh.capabilityPicks.value.pick(Capability.EMBEDDING))
    }

    @Test fun `saved picks are still selected after the app restarts`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.setCapabilityPick(Capability.SPEECH_TO_TEXT, stt)
        settings.setCapabilityPick(Capability.EMBEDDING, embedding)

        val restarted = AppSettings(prefs)
        assertEquals(stt, restarted.capabilityPicks.value.pick(Capability.SPEECH_TO_TEXT))
        assertEquals(embedding, restarted.capabilityPicks.value.pick(Capability.EMBEDDING))
        assertNull(restarted.capabilityPicks.value.pick(Capability.TEXT_TO_SPEECH))
    }

    @Test fun `clearing a pick returns that capability to the phone`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.setCapabilityPick(Capability.SPEECH_TO_TEXT, stt)
        settings.setCapabilityPick(Capability.SPEECH_TO_TEXT, null)

        assertNull(AppSettings(prefs).capabilityPicks.value.pick(Capability.SPEECH_TO_TEXT))
    }

    @Test fun `a blank pick is cleaned to on-phone on save`() {
        val settings = AppSettings(FuturesSettingsTest.FakePrefs())
        settings.setCapabilityPick(Capability.TEXT_TO_SPEECH, CapabilityPick("prov-x", " "))
        assertNull(settings.capabilityPicks.value.pick(Capability.TEXT_TO_SPEECH))
    }

    @Test fun `an unreadable saved pick falls back to on-phone defaults`() {
        val prefs =
            FuturesSettingsTest.FakePrefs().apply {
                values["capabilityPicks"] = "carrier-pigeon"
            }
        val settings = AppSettings(prefs)
        assertNull(settings.capabilityPicks.value.pick(Capability.SPEECH_TO_TEXT))
        assertNull(settings.capabilityPicks.value.pick(Capability.TEXT_TO_SPEECH))
        assertNull(settings.capabilityPicks.value.pick(Capability.EMBEDDING))
    }

    @Test fun `the image pick persists and clears like the others`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val image = CapabilityPick("prov-img", "gpt-image-1")
        assertNull(AppSettings(prefs).capabilityPicks.value.pick(Capability.IMAGE))
        val settings = AppSettings(prefs)
        settings.setCapabilityPick(Capability.IMAGE, image)
        assertEquals(image, AppSettings(prefs).capabilityPicks.value.pick(Capability.IMAGE))
        assertNull(AppSettings(prefs).capabilityPicks.value.pick(Capability.SPEECH_TO_TEXT))
        settings.setCapabilityPick(Capability.IMAGE, null)
        assertNull(AppSettings(prefs).capabilityPicks.value.pick(Capability.IMAGE))
    }
}
