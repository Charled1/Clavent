package dev.clavent.country

import dev.clavent.budget.Money
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class CountryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 30)
    private val november = "2026-11-30"

    @After fun home() {
        Home.now = Country.TURKEY
    }

    private fun live(
        tag: String,
        zone: String,
        region: String = Locale.forLanguageTag(tag).country,
    ) = Country.of(Locale.forLanguageTag(tag), ZoneId.of(zone), region)!!.also { Home.now = it }

    @Test fun `Turkey reads and writes money as before`() {
        mapOf("1.250,50" to 125_050L, "1250.5" to 125_050L, "12.500" to 1_250_000L, "450 TL" to 45_000L, "₺450" to 45_000L, "12,50" to 1_250L, "-5" to -500L)
            .forEach { (text, kurus) -> assertEquals(text, kurus, Money.parse(text)) }
        assertEquals("48.947,50", Money.format(4_894_750))
        assertEquals("12.000 TL", Money.full(1_200_000))
        assertEquals("₺", Money.sign)
        assertNull("another money is not taken for lira", Money.parse("450 USD"))
    }

    @Test fun `a comma groups in Japan and the yen has no small unit`() {
        live("ja-JP", "Asia/Tokyo")
        assertEquals(1_250L, Money.parse("1,250"))
        assertEquals(1_250L, Money.parse("1250 JPY"))
        assertEquals("1,250", Money.format(1_250))
        assertEquals("1250", Money.input(1_250))
        assertEquals(1L, Money.one)
    }

    @Test fun `Germany, the US, Kuwait and India each in their own way`() {
        live("de-DE", "Europe/Berlin")
        assertEquals(125_050L, Money.parse("1.250,50 €"))
        assertEquals("1.250,50", Money.format(125_050))
        live("en-US", "America/New_York")
        assertEquals(125_000L, Money.parse("$1,250"))
        assertEquals(1_250L, Money.parse("12.500"))
        assertEquals("12.5", Money.input(1_250))
        live("en-KW", "Asia/Kuwait")
        assertEquals(12_345L, Money.parse("12.345"))
        assertEquals(1_234_567L, Money.parse("1,234.567 KWD"))
        assertEquals("1,234.567", Money.format(1_234_567))
        live("en-IN", "Asia/Kolkata")
        assertEquals(123_456_700L, Money.parse("12,34,567"))
    }

    @Test fun `a phone in Turkish that lives in Germany keeps its language and takes the euro`() {
        val c = live("tr-TR", "Europe/Berlin", region = "DE")
        assertEquals("EUR", c.currency.currencyCode)
        assertEquals("tr", c.locale.language)
        assertEquals(".DE", c.shareSuffix)
    }

    @Test fun `the weekend is the country's`() {
        assertEquals(setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), live("ar-KW", "Asia/Kuwait").weekend)
        assertEquals(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), live("de-DE", "Europe/Berlin").weekend)
    }

    @Test fun `a phone without a country gives none`() {
        assertNull(Country.of(Locale.forLanguageTag("en"), ZoneId.of("UTC")))
    }

    private fun read(
        value: String,
        site: String,
        official: Boolean = false,
        period: String = november,
    ) = Reading(value, site, official, period)

    @Test fun `a number needs an official source or two that agree`() {
        fun of(vararg r: Reading) = CountryDoc(inflation = r.toList()).inflation(today)
        assertEquals(Known.No(Known.Why.NO_SOURCE), of())
        assertEquals(Known.No(Known.Why.ONE_UNOFFICIAL), of(read("2.6", "x.example")))
        assertEquals(Known.No(Known.Why.ONE_UNOFFICIAL), of(read("2.6", "x.example"), read("2.6", "X.example")))
        assertEquals(Known.No(Known.Why.DISAGREE), of(read("2.5", "a.example"), read("2.7", "b.example")))
        assertEquals(BigDecimal("2.6"), (of(read("2.6", "destatis.de", official = true), read("9", "x.example")) as Known.Yes).value)
        assertTrue("agree in value, not in spelling", of(read("2.5", "a.example"), read("2.50", "b.example")) is Known.Yes)
        assertTrue("out of range", of(read("2600", "destatis.de", official = true)) is Known.No)
        assertTrue("too old", of(read("2.6", "destatis.de", official = true, period = "2026-06-01")) is Known.No)
        assertTrue("not yet", of(read("2.6", "destatis.de", official = true, period = "2027-06-01")) is Known.No)
    }

    @Test fun `moving to another country forgets the first one's numbers but not where the trading day begins`() {
        val file = File(tmp.root, "country.json")
        CountryStore(file).update { it.copy(inflation = listOf(read("30", "tuik.gov.tr", true)), confirmed = true, tradingZone = "Europe/Istanbul") }
        val store = CountryStore(file)
        assertTrue(store.state.value.confirmed)
        val moved = store.update { it.movedTo("DE") }
        assertEquals(CountryDoc(region = "DE", tradingZone = "Europe/Istanbul"), moved)
        assertEquals(moved, CountryStore(file).state.value)
    }
}
