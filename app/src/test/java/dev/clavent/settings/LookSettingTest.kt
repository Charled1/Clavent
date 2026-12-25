package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.settings.AppSettings.Look
import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR-0121: the picked style counts at once and survives a restart. */
class LookSettingTest {
    @Test fun `the app starts in its own style`() {
        assertEquals(Look.CLAVENT, AppSettings(FuturesSettingsTest.FakePrefs()).look.value)
    }

    @Test fun `every style is there at once and after a restart`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val s = AppSettings(prefs)
        for (look in Look.entries) {
            s.setLook(look)
            assertEquals(look, s.look.value)
            assertEquals(look, AppSettings(prefs).look.value)
        }
    }

    @Test fun `a style this version does not know falls back to the app's own`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        prefs.edit().putString("look", "GONE").apply()
        assertEquals(Look.CLAVENT, AppSettings(prefs).look.value)
    }
}
