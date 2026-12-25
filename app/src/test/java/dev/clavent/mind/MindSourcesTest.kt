package dev.clavent.mind

import dev.clavent.budget.Dues
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Paydays
import dev.clavent.budget.Recurring
import dev.clavent.futures.Position
import dev.clavent.futures.Side
import dev.clavent.futures.TradingDay
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** Records into one number a day: what is a zero, what is missing, and what is left out (ADR-0100). */
class MindSourcesTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 22)

    private fun spent(
        back: Long,
        lira: Long,
        category: String = "Market",
        kind: Kind = Kind.VARIABLE,
    ) = Entry(today.minusDays(back), lira * 100, kind, category, "", "Kart")

    private fun at(
        day: LocalDate,
        hour: Int,
    ) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun `a day without spending is a zero only after the first record`() {
        val s = MindSources.spending(listOf(spent(4, 100), spent(4, 50), spent(2, 80), spent(1, 9_000, "Kira", Kind.FIXED)), today)
        assertEquals(150.0, s.values.getValue(today.minusDays(4)), 0.0)
        assertEquals(0.0, s.values.getValue(today.minusDays(3)), 0.0)
        assertEquals("fixed costs are not a habit", 0.0, s.values.getValue(today.minusDays(1)), 0.0)
        assertNull(s.values[today.minusDays(5)])
        assertTrue(MindSources.spending(emptyList(), today).values.isEmpty())
    }

    @Test fun `a category needs eight spending days to be watched`() {
        val rows = (1L..8L).map { spent(it * 2, 100, "Market") } + (1L..7L).map { spent(it, 40, "Kahve") } + spent(20, 10, "Kahve ")
        val names = MindSources.categories(rows, today).map { it.first }
        assertEquals("spaces do not split a category", setOf("Market", "Kahve"), names.toSet())
        assertEquals(listOf("Market"), MindSources.categories(rows.dropLast(1), today).map { it.first })
    }

    private fun rent(
        day: Int,
        category: String,
        amount: Long,
        note: String,
    ) = Recurring(category = category, kind = Kind.FIXED, amount = amount, note = note, day = day, start = YearMonth.of(2026, 1))

    @Test fun `a late payment leaves tomorrow, the rest on their day`() {
        val rows = listOf(rent(5, "Kira", 1_000_00, ""), rent(31, "Kart", 500_00, "Kredi kartı"))
        val out = MindSources.payments(Dues.recurring(rows, today, Paydays.calendar(today)))
        assertEquals(listOf(today.plusDays(1), LocalDate.of(2026, 12, 31)), out.map { it.day })
        assertEquals(listOf("Kira", "Kredi kartı"), out.map { it.label })
        assertEquals(1_000.0, out.first().amount, 0.0)
    }

    @Test fun `the card bill is no habit`() {
        val s = MindSources.spending(listOf(spent(4, 100), spent(2, 9_000, "Kredi Kartı")), today)
        assertEquals(100.0, s.values.values.sum(), 0.0)
    }

    @Test fun `only this portfolio's closed trades count`() {
        fun trade(
            id: String,
            pnl: Double?,
            context: String = "a",
            portfolio: Long = 7,
            closed: Long? = at(today, 12),
        ) = Position(
            id, dev.clavent.futures.Kind.PAPER, null, "BTCUSDT", Side.LONG, 1.0, 1.0, 0.9, 1.1, 0, 0,
            closedAt = closed, pnl = pnl, contextId = context, portfolio = portfolio,
        )
        val rows = listOf(trade("1", 8.0), trade("2", -3.0), trade("3", 90.0, "b"), trade("4", 90.0, portfolio = 1), trade("5", null), trade("6", 1.0, closed = null))
        val day = TradingDay.dayOf(at(today, 12))
        assertEquals(mapOf(day to 5.0), MindSources.paper(rows, "a", 7, today).values)
    }

    @Test fun `water is shown in glasses`() {
        val rows = listOf(9, 14).map { Measurement(metric = HealthMetric.WATER, takenAt = at(today, it), reading = Reading(250.0), source = "manual") }
        assertEquals(mapOf(today to 2.0), MindSources.totals("water", rows, zone, 1 / HealthToday.GLASS_ML).values)
    }

    @Test fun `an empty calendar day is a zero, an all-day event takes no hours and keeps its own date`() {
        val utc = today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val rows =
            listOf(
                CalEvent("Toplantı", at(today.minusDays(2), 10), at(today.minusDays(2), 11) + 1_800_000L, false, null, 1),
                CalEvent("Bayram", utc, utc + 86_400_000L, true, null, 2),
            )
        val s = MindSources.meetings(rows, today, zone)
        assertEquals(listOf(1.5, 0.0, 0.0), s.values.toSortedMap().values.toList())
        val holiday = MindSources.records(rows, zone).single { it.allDay }
        assertEquals(today.plusDays(1), holiday.start.toLocalDate())
        assertEquals(0, holiday.start.hour)
    }

    @Test fun `messages are counted from chat apps only`() {
        fun n(
            pkg: String,
            back: Long,
        ) = NotificationEntry("$pkg$back", pkg, "t", "x", at(today.minusDays(back), 9))
        val s = MindSources.messages(listOf(n("com.whatsapp", 2), n("com.whatsapp", 0), n("bank", 1)), setOf("com.whatsapp"), today, zone)
        assertEquals(listOf(1.0, 0.0, 1.0), s.values.toSortedMap().values.toList())
    }
}
