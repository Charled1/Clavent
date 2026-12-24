package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Öğrenen hafıza switches: auto-learn on by default, save-without-asking off, both persisted. */
class AppSettingsAutoLearnTest {
    @Test fun `defaults are learn on and save-without-asking off`() {
        val settings = AppSettings(FuturesSettingsTest.FakePrefs())

        assertTrue(settings.autoLearn.value)
        assertFalse(settings.autoLearnSilently.value)
    }

    @Test fun `turning learning off keeps using what is saved, and an old off switch stays off`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setAutoLearn(false)
        assertTrue(AppSettings(prefs).useSavedMemory.value)

        val old = FuturesSettingsTest.FakePrefs()
        old.edit().putBoolean("autoLearn", false).apply()
        assertFalse(AppSettings(old).useSavedMemory.value)
        AppSettings(old).setUseSavedMemory(true)
        assertTrue(AppSettings(old).useSavedMemory.value)
    }

    @Test fun `switches persist across instances`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)

        settings.setAutoLearn(false)
        settings.setAutoLearnSilently(true)

        val reopened = AppSettings(prefs)
        assertFalse(reopened.autoLearn.value)
        assertTrue(reopened.autoLearnSilently.value)
    }
}
