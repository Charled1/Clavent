package dev.clavent.futures

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object TradingDay {
    /**
     * Where the user's trading day begins and ends. The app sets it once, when Vadeli is first opened, and it stays: a trip or
     * a changed country must not start a new day in the middle of one whose loss limit is used up.
     */
    @Volatile var zone: ZoneId = ZoneId.of("Europe/Istanbul")

    fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
}
