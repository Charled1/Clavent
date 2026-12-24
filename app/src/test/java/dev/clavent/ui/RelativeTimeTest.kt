package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class RelativeTimeTest {
    private val z = ZoneId.of("Europe/Istanbul")
    private val now = ZonedDateTime.of(2026, 11, 14, 19, 0, 0, 0, z).toInstant().toEpochMilli()

    private fun at(
        d: Int,
        h: Int,
        m: Int,
    ) = ZonedDateTime.of(2026, 11, d, h, m, 0, 0, z).toInstant().toEpochMilli()

    @Test fun under_a_minute_is_now() = assertEquals(Ago.Now, ago(now - 30_000, now, z))

    @Test fun minutes() = assertEquals(Ago.Minutes(8), ago(at(14, 18, 52), now, z))

    @Test fun hours_same_day() = assertEquals(Ago.Hours(3), ago(at(14, 16, 0), now, z))

    @Test fun calendar_yesterday_even_if_under_24h() = assertEquals(Ago.Yesterday, ago(at(13, 23, 0), now, z))

    @Test fun days_up_to_six() = assertEquals(Ago.Days(6), ago(at(8, 12, 0), now, z))

    @Test fun older_is_date() = assertEquals(Ago.OnDate(LocalDate.of(2026, 11, 7)), ago(at(7, 12, 0), now, z))

    @Test fun future_clamps_to_now() = assertEquals(Ago.Now, ago(now + 60_000, now, z))
}
