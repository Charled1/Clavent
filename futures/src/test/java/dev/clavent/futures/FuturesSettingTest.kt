package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0075: agent-proposable settings validate against the caps that already exist in code. */
class FuturesSettingTest {
    @Test fun leverageCapIsTheExisting125() {
        assertEquals(125, FuturesCaps.MAX_LEVERAGE)
        assertTrue(FuturesSetting.LEVERAGE.validate("125").isSuccess)
        val over = FuturesSetting.LEVERAGE.validate("126").exceptionOrNull()
        assertTrue(over?.message.orEmpty().contains("125"))
        assertTrue(FuturesSetting.LEVERAGE.validate("0").isFailure)
    }

    @Test fun r2BufferCapIsTheOrderGate100() {
        assertTrue(FuturesSetting.R2.validate("100").isSuccess)
        assertTrue(FuturesSetting.R2.validate("100.1").isFailure)
        assertTrue(FuturesSetting.R2.validate("-1").isFailure)
    }

    @Test fun thresholdFloorsMatchTheOrderGate() {
        assertTrue(FuturesSetting.R6.validate("-1").isFailure)
        assertTrue(FuturesSetting.R8B.validate("-0.5").isFailure)
        assertTrue(FuturesSetting.R8B.validate("NaN").isFailure)
        // R1 is finite-only in OrderGate (no sign floor), so a negative floor is valid there too.
        assertTrue(FuturesSetting.R1.validate("-0.5").isSuccess)
    }

    @Test fun intSettingsMustBeWholeAndPositive() {
        assertTrue(FuturesSetting.DAILY_TRADE_LIMIT.validate("2.5").isFailure)
        assertTrue(FuturesSetting.DAILY_TRADE_LIMIT.validate("0").isFailure)
        assertEquals("10", FuturesSetting.OPEN_POSITION_LIMIT.validate("10").getOrThrow())
        assertTrue(FuturesSetting.OPEN_POSITION_LIMIT.validate("11").isFailure)
        assertTrue(FuturesSetting.OPEN_POSITION_LIMIT.validate("0").isFailure)
        assertTrue(FuturesSetting.SCAN_INTERVAL_MIN.validate("0").isFailure)
        assertTrue(FuturesSetting.PAPER_START.validate("-100").isFailure)
        assertEquals("30", FuturesSetting.SCAN_INTERVAL_MIN.validate("30.0").getOrThrow())
    }

    @Test fun marginModeIsCrossOrIsolatedOnly() {
        assertEquals("cross", FuturesSetting.MARGIN_MODE.validate(" Cross ").getOrThrow())
        assertTrue(FuturesSetting.MARGIN_MODE.validate("portfolio").isFailure)
    }

    @Test fun namesCoverAliasesAndHistoryKeys() {
        assertEquals(FuturesSetting.DAILY_TRADE_LIMIT, FuturesSetting.fromName("r8a"))
        assertEquals(FuturesSetting.PAPER_ANALYSIS_LIMIT, FuturesSetting.fromName("VIRTUAL_ANALYSIS_LIMIT"))
        assertEquals(FuturesSetting.PAPER_START, FuturesSetting.fromName("virtual_portfolio_limit"))
        assertNull(FuturesSetting.fromName("api_key"))
        assertEquals(FuturesSetting.LEVERAGE, FuturesSetting.fromHistory("leverage", null))
        assertEquals(FuturesSetting.R8B, FuturesSetting.fromHistory("R8b", "R8B"))
        assertEquals(FuturesSetting.DAILY_TRADE_LIMIT, FuturesSetting.fromHistory("R8a_tradesPerDay", null))
        assertNull(FuturesSetting.fromHistory("learnedRule:L1", "L1"))
    }

    @Test fun currentValuesComeFromRuleSetAndSettings() {
        val rules = RuleSet(leverage = 7, marginMode = "isolated", r8aTradesPerDay = 3, r5Losses = 4, r5PauseHours = 12)
        assertEquals("7", FuturesSetting.LEVERAGE.currentValue(rules, 45, 500, 12))
        assertEquals("isolated", FuturesSetting.MARGIN_MODE.currentValue(rules, 45, 500, 12))
        assertEquals("3", FuturesSetting.DAILY_TRADE_LIMIT.currentValue(rules, 45, 500, 12))
        assertEquals("4", FuturesSetting.LOSS_COUNT.currentValue(rules, 45, 500, 12))
        assertEquals("45", FuturesSetting.SCAN_INTERVAL_MIN.currentValue(rules, 45, 500, 12))
        assertEquals("500", FuturesSetting.PAPER_START.currentValue(rules, 45, 500, 12))
        assertEquals("12", FuturesSetting.PAPER_ANALYSIS_LIMIT.currentValue(rules, 45, 500, 12))
        assertEquals("2.5", FuturesSetting.R8B.currentValue(RuleSet(), 60, 1000, 24))
    }
}
