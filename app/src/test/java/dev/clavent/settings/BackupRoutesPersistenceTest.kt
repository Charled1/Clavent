package dev.clavent.settings

import dev.clavent.engine.DshRoute
import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** ROADMAP 3b-1: the backup model chain is a Settings choice like the primary route — prefs, capped, cleaned. */
class BackupRoutesPersistenceTest {
    private val backup1 = DshRoute("prov-b", "model-b")
    private val backup2 = DshRoute("prov-c", "model-c")
    private val backup3 = DshRoute("prov-d", "model-d")

    @Test fun `no backups until the user picks some`() {
        val fresh = AppSettings(FuturesSettingsTest.FakePrefs())
        assertEquals(emptyList<DshRoute>(), fresh.backupRoutes.value)
    }

    @Test fun `a saved chain is still selected after the app restarts`() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setBackupRoutes(listOf(backup1, backup2))
        assertEquals(listOf(backup1, backup2), AppSettings(prefs).backupRoutes.value)
        AppSettings(prefs).setBackupRoutes(listOf(backup2))
        assertEquals(listOf(backup2), AppSettings(prefs).backupRoutes.value)
    }

    @Test fun `the chain is cleaned on save - primary, duplicates, blanks out, at most two`() {
        val settings = AppSettings(FuturesSettingsTest.FakePrefs())
        settings.setBackupRoutes(
            listOf(
                backup1,
                DshRoute(settings.dshProvider.value, settings.dshModel.value),
                backup1,
                DshRoute("", "model-x"),
                backup2,
                backup3,
            ),
        )
        assertEquals(listOf(backup1, backup2), settings.backupRoutes.value)
    }

    @Test fun `an unreadable saved chain falls back to no backups`() {
        val prefs = FuturesSettingsTest.FakePrefs().apply { values["dshBackupRoutes"] = "carrier-pigeon" }
        assertEquals(emptyList<DshRoute>(), AppSettings(prefs).backupRoutes.value)
    }
}
