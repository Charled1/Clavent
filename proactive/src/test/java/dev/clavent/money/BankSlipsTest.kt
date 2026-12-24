package dev.clavent.money

import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BankSlipsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val at = LocalDate.parse("2026-12-22").atTime(12, 40).atZone(zone).toInstant().toEpochMilli()

    private fun read(
        text: String,
        title: String = "Banka",
    ) = BankSlips.read("com.bank", "Banka", title, text, at, zone)

    private fun got(text: String) = (read(text) as SlipRead.Got).slip

    @Test fun `spending is read with its place`() {
        val a = got("22.12.2026 12:40 tarihinde MIGROS TICARET A.S.'de 486,00 TL harcama yapıldı. Kullanılabilir bakiye 12.300,50 TL")
        assertEquals(listOf(48_600L, SlipSort.SPEND, "Migros Ticaret", "Market", "12:40"), listOf(a.amount, a.sort, a.place, a.category, a.time))
        val b = got("Banka kartınızla SHELL PETROL işyerinde 900 TL tutarında işlem gerçekleşti.")
        assertEquals(90_000L to "Ulaşım", b.amount to b.category)
        assertEquals(134_950L, got("1.349,50 TL ödemeniz alınmıştır. İşyeri: Trendyol").amount)
        assertEquals("Trendyol", got("1.349,50 TL ödemeniz yapıldı. İşyeri: Trendyol").place)
    }

    @Test fun `the balance is never taken for the amount`() {
        assertEquals(20_000L, got("Bakiyeniz 5.000,00 TL. ATM'den 200,00 TL para çekildi.").amount)
    }

    @Test fun `pay and other money coming in are told apart`() {
        assertEquals(SlipSort.PAY, got("Hesabınıza 42.000,00 TL maaş ödemeniz yatırıldı.").sort)
        assertEquals(SlipSort.INCOME, got("Hesabınıza 1.500 TL gelen FAST: AYŞE YILMAZ").sort)
        assertEquals(SlipSort.SPEND, got("AHMET KAYA adlı kişiye 750 TL FAST gönderildi").sort)
    }

    @Test fun `a credit card purchase is left to the card bill`() {
        assertEquals(SlipRead.Card, read("Kredi kartınızla MIGROS'ta 486,00 TL harcama yaptınız."))
    }

    @Test fun `codes, campaigns, limits and refused payments are not payments`() {
        for (text in listOf(
            "486,00 TL ödeme için şifreniz 123456",
            "500 TL harcamana 50 TL kazan! Hemen katıl",
            "Kart ekstreniz 8.047,00 TL, son ödeme 28.12.2026",
            "MIGROS'ta 486,00 TL işlem yetersiz bakiye nedeniyle gerçekleşmedi",
            "Yeni mesajınız var",
            "Kullanılabilir limitiniz 25.000 TL olarak güncellendi",
        )) assertEquals(text, SlipRead.Other, read(text))
    }

    @Test fun `the same notification twice is one slip`() {
        assertEquals(got("MIGROS'ta 486,00 TL harcama").id, got("MIGROS'ta 486,00 TL harcama").id)
    }

    @Test fun `the user's own filing wins and an entry told in chat is recognised`() {
        val slip = got("BIZIM KOSE'de 280 TL harcama yapıldı")
        val day = LocalDate.parse("2026-12-22")
        val old = listOf(Entry(day.minusDays(9), 26_000, Kind.VARIABLE, "Yemek", "bizim köşe öğle", ""))
        assertEquals("Yemek", BankSlips.learned(slip, old))
        assertNull(BankSlips.twin(slip, old))
        assertNotNull(BankSlips.twin(slip, listOf(Entry(day, 28_000, Kind.VARIABLE, "Yemek", "Öğle", ""))))
        assertNull(BankSlips.twin(slip, listOf(Entry(day, 28_000, Kind.INCOME, "Hediye", "", ""))))
    }

    @Test fun `bank days skip weekends and national days`() {
        val b = BankDays(listOf(LocalDate.parse("2027-03-09")))
        assertEquals(LocalDate.parse("2026-12-31"), b.before(LocalDate.parse("2027-01-03")))
        assertEquals(LocalDate.parse("2027-01-04"), b.after(LocalDate.parse("2027-01-01")))
        assertTrue(!b.open(LocalDate.parse("2027-03-09")))
    }
}
