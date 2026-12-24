package dev.clavent.proactive

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A day heading on the Proactive screen. */
sealed interface DayLabel {
    data object Today : DayLabel

    data object Yesterday : DayLabel

    data class Date(val date: LocalDate) : DayLabel
}

/** Cards grouped by local day, newest day first and newest card first inside each day. */
fun groupByDay(
    cards: List<ProactiveCard>,
    today: LocalDate,
    zone: ZoneId,
): List<Pair<DayLabel, List<ProactiveCard>>> =
    cards.sortedByDescending { it.createdAt }
        .groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
        .map { (d, list) ->
            val label =
                when (d) {
                    today -> DayLabel.Today
                    today.minusDays(1) -> DayLabel.Yesterday
                    else -> DayLabel.Date(d)
                }
            label to list
        }
