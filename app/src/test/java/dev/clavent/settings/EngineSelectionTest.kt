package dev.clavent.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSelectionTest {
    @Test fun freshInstallDefaultsToDsh() {
        val selected = EngineSelection.initial(null, migrated = false)
        assertEquals(AppSettings.ENGINE_DSH, selected.engine)
        assertTrue(selected.migrated)
    }

    @Test fun upgradeAlwaysReturnsToDshAndLegacyChoicesAreNotSelectable() {
        val upgraded = EngineSelection.initial(AppSettings.ENGINE_CLAUDE, migrated = false)
        assertEquals(AppSettings.ENGINE_DSH, upgraded.engine)
        assertTrue(upgraded.migrated)
        val oldChoice = EngineSelection.initial(AppSettings.ENGINE_OPENCODE, migrated = true)
        assertEquals(AppSettings.ENGINE_DSH, oldChoice.engine)
        assertTrue(oldChoice.changed)
        val current = EngineSelection.initial(AppSettings.ENGINE_DSH, migrated = true)
        assertEquals(AppSettings.ENGINE_DSH, current.engine)
        assertFalse(current.changed)
    }

    @Test fun onlyDshIsUserSelectable() {
        assertEquals(listOf(AppSettings.ENGINE_DSH), AppSettings.ENGINES.map { it.first })
    }

    @Test fun invalidStoredValueFallsBackToDsh() {
        val selected = EngineSelection.initial("unknown", migrated = true)
        assertEquals(AppSettings.ENGINE_DSH, selected.engine)
        assertTrue(selected.changed)
    }
}
