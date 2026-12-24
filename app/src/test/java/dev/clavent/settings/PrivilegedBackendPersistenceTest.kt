package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.selfadb.PrivilegedBackendChoice
import org.junit.Assert.assertEquals
import org.junit.Test

/** The privileged-backend choice (Phone control): both/Shizuku-first by default, and the pick survives a restart. */
class PrivilegedBackendPersistenceTest {
    @Test fun `the default backend is both with shizuku first`() {
        val fresh = AppSettings(FuturesSettingsTest.FakePrefs())
        assertEquals(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST, fresh.privilegedBackend.value)
    }

    @Test fun `a saved backend choice is still selected after the app restarts`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setPrivilegedBackend(PrivilegedBackendChoice.SELF_ADB_ONLY)
        assertEquals(PrivilegedBackendChoice.SELF_ADB_ONLY, AppSettings(prefs).privilegedBackend.value)
        AppSettings(prefs).setPrivilegedBackend(PrivilegedBackendChoice.SHIZUKU_ONLY)
        assertEquals(PrivilegedBackendChoice.SHIZUKU_ONLY, AppSettings(prefs).privilegedBackend.value)
    }

    @Test fun `an unreadable saved backend falls back to both with shizuku first`() {
        val prefs = FuturesSettingsTest.FakePrefs().apply { values["privilegedBackend"] = "carrier-pigeon" }
        assertEquals(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST, AppSettings(prefs).privilegedBackend.value)
    }
}
