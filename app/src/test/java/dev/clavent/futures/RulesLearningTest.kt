package dev.clavent.futures

import dev.clavent.futures.FuturesSettingsTest.FakePrefs
import dev.clavent.futures.FuturesSettingsTest.FakeSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** H3: a learned threshold (from experiments) may loosen a rule, but only with device confirmation. */
class RulesLearningTest {
    private val store = InMemoryFuturesStore()
    private val settings = FuturesSettings(FakePrefs(), FakeSecrets(), store)

    @Test fun learnedTighteningNeedsNoConfirmation() {
        settings.applyLearned(RuleKey.R8B, 3.0, confirmed = false)
        assertEquals(3.0, settings.rules.value.r8bMinRr, 0.0)
        assertEquals("learning", store.ruleChanges().single().by)
    }

    @Test fun learnedLooseningWithoutConfirmationChangesNothing() {
        assertThrows(IllegalStateException::class.java) { settings.applyLearned(RuleKey.R8B, 1.5, confirmed = false) }
        assertEquals(2.5, settings.rules.value.r8bMinRr, 0.0)
        assertTrue(store.ruleChanges().isEmpty())
    }

    @Test fun confirmedLearnedLooseningIsAppliedRecordedAndRevertable() {
        settings.applyLearned(RuleKey.R8B, 1.5, confirmed = true)
        assertEquals(1.5, settings.rules.value.r8bMinRr, 0.0)
        val change = store.ruleChanges().single()
        assertEquals("learning", change.by)
        assertEquals("experiment", change.reason)
        assertEquals(2.5, change.old!!, 0.0)
        assertEquals(1.5, change.new!!, 0.0)
        assertTrue(AgentRules(settings, store, System::currentTimeMillis).undo(change.id) is AgentRules.Outcome.Done)
        assertEquals(2.5, settings.rules.value.r8bMinRr, 0.0)
    }
}
