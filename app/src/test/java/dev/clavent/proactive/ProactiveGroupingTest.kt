package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ProactiveGroupingTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 11, 28)

    private fun at(
        d: LocalDate,
        h: Int,
    ) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    private fun card(
        id: String,
        t: Long,
    ) = ProactiveCard(id, CardSource.RULE, Kinds.UNREAD, "t", "b", null, t, Route.FEED)

    @Test fun groups_today_yesterday_and_older_newest_first() {
        val groups =
            groupByDay(
                listOf(card("a", at(today, 9)), card("b", at(today, 14)), card("c", at(today.minusDays(1), 8)), card("d", at(today.minusDays(3), 8))),
                today,
                zone,
            )
        assertEquals(listOf(DayLabel.Today, DayLabel.Yesterday, DayLabel.Date(today.minusDays(3))), groups.map { it.first })
        assertEquals(listOf("b", "a"), groups.first().second.map { it.id })
    }
}
