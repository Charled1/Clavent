package dev.clavent.ui.futures

import dev.clavent.futures.Card
import dev.clavent.futures.RuleKey
import dev.clavent.futures.Summary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** H3: which learned threshold cards loosen a rule (and so ask for device confirmation). */
class LearnedThresholdTest {
    private val stats = Summary(30, 60.0, 0.4, 2.0, 10.0)

    private fun card(
        key: RuleKey,
        new: Double,
    ) = Card.Threshold("t", key, 0.0, new, stats, stats)

    @Test fun lowerMinimumRewardRiskLoosens() {
        assertTrue(loosens(card(RuleKey.R8B, 1.5), 2.5))
        assertFalse(loosens(card(RuleKey.R8B, 3.0), 2.5))
    }

    @Test fun higherRiskPercentLoosens() {
        assertTrue(loosens(card(RuleKey.R6, 6.0), 5.0))
        assertFalse(loosens(card(RuleKey.R6, 4.0), 5.0))
    }

    @Test fun sameValueIsNotALoosening() {
        assertFalse(loosens(card(RuleKey.R8B, 2.5), 2.5))
    }
}
