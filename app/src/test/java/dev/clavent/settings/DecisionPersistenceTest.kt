package dev.clavent.settings

import dev.clavent.decision.DecisionConfig
import dev.clavent.futures.FuturesSettingsTest
import org.junit.Assert.assertTrue
import org.junit.Test

/** 4c: the decision model stayed on only until the next app start (every update): the saved value was never read back. */
class DecisionPersistenceTest {
    @Test fun aSavedDecisionModelIsStillOnAfterTheAppRestarts() {
        val prefs = FuturesSettingsTest.FakePrefs()
        AppSettings(prefs).setDecision(DecisionConfig(enabled = true))
        assertTrue(AppSettings(prefs).decision.value.enabled)
    }
}
