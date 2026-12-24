package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.proactive.ProactiveEngine
import dev.clavent.signal.Area
import dev.clavent.signal.MindWake
import dev.clavent.signal.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0100: what Proaktif's model may see by default, and that an earlier "off" is respected. */
class MindSettingsTest {
    @Test fun `health, messages and screen time stay on the phone unless the user says otherwise`() {
        val s = AppSettings(FuturesSettingsTest.FakePrefs())
        val phone = setOf(Area.HEALTH, Area.MESSAGES, Area.SCREEN)
        assertEquals(Area.entries.associateWith { if (it in phone) Share.PHONE else Share.MODEL }, s.mindShares.value)
        assertTrue(s.mindNight.value)
        assertEquals(MindWake.DAY_LIMIT, s.mindDayWakes.value)
    }

    @Test fun `a source switched off before the update stays off`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setProactiveSource(ProactiveEngine.SOURCE_BUDGET, false)
        assertEquals(Share.OFF, AppSettings(prefs).mindShares.value[Area.BUDGET])
    }

    @Test fun `an area carries its notification cards along and survives a restart`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val s = AppSettings(prefs)
        s.setMindShare(Area.MESSAGES, Share.OFF)
        s.setMindShare(Area.HEALTH, Share.MODEL)
        s.setMindDayWakes(99)
        s.setMindNight(false)
        val again = AppSettings(prefs)
        assertFalse(ProactiveEngine.SOURCE_MESSAGES in again.proactiveSources.value)
        assertEquals(Share.OFF, again.mindShares.value[Area.MESSAGES])
        assertEquals(Share.MODEL, again.mindShares.value[Area.HEALTH])
        assertEquals(MindWake.MAX_DAY_LIMIT, again.mindDayWakes.value)
        assertFalse(again.mindNight.value)
        again.setMindShare(Area.MESSAGES, Share.PHONE)
        assertTrue(ProactiveEngine.SOURCE_MESSAGES in again.proactiveSources.value)
    }
}
