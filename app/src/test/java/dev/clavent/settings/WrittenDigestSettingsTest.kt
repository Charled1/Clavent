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
        assertTrue(settings.digest.enabled.value)
        assertTrue(settings.digest.morningOn.value)
        assertTrue(settings.digest.eveningOn.value)
        assertEquals(LocalTime.of(8, 0), settings.digest.morningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digest.eveningTimeOrNull())

        settings.digest.setMorningTime("7:05")
        settings.digest.setEveningTime("22:30")
        val again = AppSettings(prefs)
        assertEquals(LocalTime.of(7, 5), again.digest.morningTimeOrNull())
        assertEquals(LocalTime.of(22, 30), again.digest.eveningTimeOrNull())
    }

    @Test fun offSwitchesTurnTheirSlotTimeNull_andInvalidTimesAreIgnored() {
        val prefs = FuturesSettingsTest.FakePrefs()
        val settings = AppSettings(prefs)
        settings.digest.setMorningTime("25:99")
        settings.digest.setEveningTime("abc")
        assertEquals(LocalTime.of(8, 0), settings.digest.morningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digest.eveningTimeOrNull())

        settings.digest.setMorningOn(false)
        assertNull(settings.digest.morningTimeOrNull())
        assertEquals(LocalTime.of(21, 0), settings.digest.eveningTimeOrNull())

        settings.digest.setEnabled(false)
        assertNull(settings.digest.eveningTimeOrNull())
        val again = AppSettings(prefs)
        assertNull(again.digest.eveningTimeOrNull())
    }

    @Test fun habitMemoryJsonRoundTrips() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setHabitMemoryJson("""{"lastShownDate":"2026-12-14"}""")
        assertEquals("""{"lastShownDate":"2026-12-14"}""", AppSettings(prefs).habitMemoryJson())
        assertNull(AppSettings(FuturesSettingsTest.FakePrefs()).habitMemoryJson())
    }
}
