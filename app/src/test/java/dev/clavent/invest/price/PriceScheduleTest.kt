package dev.clavent.invest.price

import dev.clavent.invest.AssetClass
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PriceScheduleTest {
    private fun at(s: String) = LocalDateTime.parse(s)

    // 2026-11-28 is a Saturday, 2026-11-26 a Thursday.
    @Test fun bistClosedOnWeekendOncePerDay() {
        assertFalse(PriceSchedule.due(AssetClass.BIST, at("2026-11-28T09:00"), at("2026-11-28T12:00")))
        assertTrue(PriceSchedule.due(AssetClass.BIST, at("2026-11-27T18:00"), at("2026-11-28T12:00")))
        assertFalse(PriceSchedule.marketOpen(at("2026-11-28T12:00")))
    }

    @Test fun bistHourlyWhileOpen() {
        assertFalse(PriceSchedule.due(AssetClass.BIST, at("2026-11-26T10:30"), at("2026-11-26T11:00")))
        assertTrue(PriceSchedule.due(AssetClass.BIST, at("2026-11-26T09:59"), at("2026-11-26T11:00")))
        assertTrue(PriceSchedule.due(AssetClass.GOLD, null, at("2026-11-26T11:00")))
    }

    @Test fun cryptoEveryFifteenMinutes() {
        assertFalse(PriceSchedule.due(AssetClass.CRYPTO, at("2026-11-26T10:46"), at("2026-11-26T11:00")))
        assertTrue(PriceSchedule.due(AssetClass.CRYPTO, at("2026-11-26T10:44"), at("2026-11-26T11:00")))
    }

    @Test fun fundOnceInTheEvening() {
        assertFalse(PriceSchedule.due(AssetClass.FUND, null, at("2026-11-26T17:00")))
        assertTrue(PriceSchedule.due(AssetClass.FUND, at("2026-11-25T19:00"), at("2026-11-26T19:00")))
        assertFalse(PriceSchedule.due(AssetClass.FUND, at("2026-11-26T18:45"), at("2026-11-26T19:00")))
    }

    @Test fun depositNever() {
        assertFalse(PriceSchedule.due(AssetClass.DEPOSIT, null, at("2026-11-26T11:00")))
    }

    // Review #2: stale means "should have been updated by now and was not", not "not from today".
    @Test fun fundStaleOnlyAfterTheEveningRun() {
        val lastEvening = at("2026-11-25T19:00")
        assertFalse(PriceSchedule.stale(AssetClass.FUND, lastEvening, at("2026-11-26T10:00")))
        assertTrue(PriceSchedule.stale(AssetClass.FUND, lastEvening, at("2026-11-26T21:00")))
    }

    @Test fun bistNotStaleAtTheOpen() {
        val sunday = at("2026-11-22T23:00")
        assertFalse(PriceSchedule.stale(AssetClass.BIST, sunday, at("2026-11-23T10:05")))
        assertTrue(PriceSchedule.stale(AssetClass.BIST, sunday, at("2026-11-23T13:00")))
    }

    @Test fun cryptoStaleAfterTwoHours() {
        assertFalse(PriceSchedule.stale(AssetClass.CRYPTO, at("2026-11-26T10:00"), at("2026-11-26T11:30")))
        assertTrue(PriceSchedule.stale(AssetClass.CRYPTO, at("2026-11-26T10:00"), at("2026-11-26T12:30")))
        assertTrue(PriceSchedule.stale(AssetClass.CRYPTO, null, at("2026-11-26T12:30")))
        assertFalse(PriceSchedule.stale(AssetClass.DEPOSIT, null, at("2026-11-26T12:30")))
    }
}
