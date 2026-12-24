package dev.clavent.futures

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object TradingDay {
    val ZONE: ZoneId = ZoneId.of("Europe/Istanbul")

    fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZONE).toLocalDate()
}
