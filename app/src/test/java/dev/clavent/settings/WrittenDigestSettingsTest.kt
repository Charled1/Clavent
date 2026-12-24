package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/** Written-digest settings: defaults, the off switches and HH:mm validation, persisted across instances. */
class WrittenDigestSettingsTest {
    @Test fun defaultsAreOnWithMorningAndEveningTimes_andSurviveRestart() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        assertTrue(settings.writtenDigestEnabled.value)
        assertTrue(settings.writtenDigestMorningOn.value)
        assertTrue(settings.writtenDigestEveningOn.value)
        assertEquals(LocalTime.of(8, 0), settings.digestMorningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digestEveningTimeOrNull())

        settings.setWrittenDigestMorningTime("7:05")
        settings.setWrittenDigestEveningTime("22:30")
        val again = AppSettings(prefs)
        assertEquals(LocalTime.of(7, 5), again.digestMorningTimeOrNull())
        assertEquals(LocalTime.of(22, 30), again.digestEveningTimeOrNull())
    }

    @Test fun offSwitchesTurnTheirSlotTimeNull_andInvalidTimesAreIgnored() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.setWrittenDigestMorningTime("25:99")
        settings.setWrittenDigestEveningTime("abc")
        assertEquals(LocalTime.of(8, 0), settings.digestMorningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digestEveningTimeOrNull())

        settings.setWrittenDigestMorningOn(false)
        assertNull(settings.digestMorningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digestEveningTimeOrNull())

        settings.setWrittenDigestEnabled(false)
        assertNull(settings.digestEveningTimeOrNull())
        val again = AppSettings(prefs)
        assertNull(again.digestEveningTimeOrNull())
    }

    @Test fun habitMemoryJsonRoundTrips() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setHabitMemoryJson("""{"lastShownDate":"2026-12-14"}""")
        assertEquals("""{"lastShownDate":"2026-12-14"}""", AppSettings(prefs).habitMemoryJson())
        assertNull(AppSettings(FuturesSettingsTest.FakePrefs()).habitMemoryJson())
    }
}
