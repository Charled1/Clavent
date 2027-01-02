package dev.clavent.ui.futures

import dev.clavent.futures.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class ChartWordsTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(text: String) = Instant.parse(text).epochSecond.toDouble()

    @Test fun `the first label of each day names the day in the phone's own time`() {
        val words = ChartWords(Locale.ENGLISH, Timeframe.H1, zone)
        // 21:30 UTC is already the next day in Istanbul.
        val labels = words.axis(listOf(at("2027-01-01T18:00:00Z"), at("2027-01-01T21:30:00Z"), at("2027-01-02T05:00:00Z")))
        assertEquals(listOf("1 Jan", "2 Jan", "08:00"), labels.values.toList())
        assertEquals("1 Jan", ChartWords(Locale.ENGLISH, Timeframe.D1, zone).axis(listOf(at("2027-01-01T00:00:00Z"))).values.single())
    }

    @Test fun `numbers follow the phone's language`() {
        assertEquals("68.775,74", ChartWords(Locale.forLanguageTag("tr"), Timeframe.H1, zone).number(68_775.741, 2))
        assertEquals("68,775.74", ChartWords(Locale.ENGLISH, Timeframe.H1, zone).number(68_775.741, 2))
    }
}
