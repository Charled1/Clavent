package dev.clavent.invest.price

import dev.clavent.country.Home
import dev.clavent.invest.AssetClass
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * When a class needs a new price (spec "Fiyatlar", model-free): crypto every 15 minutes; shares, gold and commodities
 * hourly while the market is open and once a day otherwise; funds once a day after 18:30; deposits never.
 * Times are the country's own; its market is taken to be open 10:00 to 18:30 as in Istanbul, since only the pace of asking hangs on it.
 */
object PriceSchedule {
    private val OPEN: LocalTime = LocalTime.of(10, 0)
    private val CLOSE: LocalTime = LocalTime.of(18, 30)
    private val OPEN_GRACE: LocalTime = LocalTime.of(11, 30)
    private val FUND_GRACE: LocalTime = LocalTime.of(20, 0)

    fun marketOpen(now: LocalDateTime): Boolean =
        now.dayOfWeek !in Home.now.weekend && !now.toLocalTime().isBefore(OPEN) &&
            now.toLocalTime().isBefore(CLOSE)

    fun due(
        cls: AssetClass,
        last: LocalDateTime?,
        now: LocalDateTime,
    ): Boolean {
        val notToday = last == null || last.toLocalDate() != now.toLocalDate()
        return when (cls) {
            AssetClass.DEPOSIT -> false
            AssetClass.CRYPTO -> last == null || Duration.between(last, now).toMinutes() >= 15
            AssetClass.FUND -> notToday && !now.toLocalTime().isBefore(CLOSE)
            AssetClass.BIST, AssetClass.GOLD, AssetClass.COMMODITY ->
                if (marketOpen(now)) last == null || Duration.between(last, now).toMinutes() >= 60 else notToday
        }
    }

    /**
     * A price is stale when it should have been refreshed by now and was not (spec: "could not be updated that day"),
     * with a grace period so a check right after the open or before the evening fund run does not cry wolf: crypto
     * older than 2 hours; a fund missing yesterday's evening price after 20:00; shares, gold and commodities older than
     * 26 hours, or older than 3 hours once the market has been open for 90 minutes. Deposits never.
     */
    fun stale(
        cls: AssetClass,
        last: LocalDateTime?,
        now: LocalDateTime,
    ): Boolean {
        if (cls == AssetClass.DEPOSIT) return false
        if (last == null) return true
        val age = Duration.between(last, now)
        return when (cls) {
            AssetClass.DEPOSIT -> false
            AssetClass.CRYPTO -> age.toMinutes() > 120
            AssetClass.FUND -> {
                val expected = if (now.toLocalTime().isBefore(FUND_GRACE)) now.toLocalDate().minusDays(1) else now.toLocalDate()
                last.toLocalDate().isBefore(expected)
            }
            AssetClass.BIST, AssetClass.GOLD, AssetClass.COMMODITY ->
                age.toHours() >= 26 || (marketOpen(now) && !now.toLocalTime().isBefore(OPEN_GRACE) && age.toMinutes() > 180)
        }
    }
}
