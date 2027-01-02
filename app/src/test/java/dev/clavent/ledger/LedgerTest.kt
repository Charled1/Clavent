package dev.clavent.ledger

import dev.clavent.mcp.UndoEntry
import dev.clavent.ui.settings.parseWhatDidIActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class LedgerTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 31)

    private fun at(clock: String) = ZonedDateTime.parse("${day}T$clock:00+03:00").toInstant()

    private fun dsh(
        clock: String,
        tool: String,
        verdict: String = "ALLOW",
        via: String = "user",
        detail: String = "",
    ) = "${at(clock)} dsh session=s tool=mcp__phone__$tool $verdict via=$via detail=$detail"

    private val lines =
        listOf(
            dsh("02:00", "health_week", via = "read"),
            dsh("03:40", "mail_search", via = "task allow-list", detail = "Mart faturası"),
            dsh("06:30", "calendar_add", detail = "İlaç notu"),
            dsh("07:10", "budget_edit", detail = "Ödemeler ayrıldı"),
            dsh("07:20", "sms_send", verdict = "DENY", via = "user"),
            "${at("07:30")} grant id=1 scope=calendar_add/x action=used",
            "${at("03:15")} futures order complete position=9",
        )

    private val trade = LedgerTrade("9", at("03:15"), "LINK aldı", open = true)
    private val undo = listOf(UndoEntry("u-1", "calendar_delete", "calendar_delete", at("06:30").toEpochMilli() + 900))
    private val all = Ledger.of(parseWhatDidIActions(lines), undo, listOf(trade), listOf(LedgerJob("j", at("05:00"), "Sabah özeti", ok = true)))

    @Test fun `each line says who, when and what it rests on`() {
        val mail = all.first { it.title == "Mart faturası" }
        assertEquals("ayiklayici", mail.who)
        assertEquals(LedgerBasis.TASK_RULE, mail.basis)
        assertEquals(LedgerBasis.YOU, all.first { it.who == "gunkuran" }.basis)
        assertTrue(all.first { it.who == "olcumcu" }.looked)
        assertTrue(all.first { it.tool.endsWith("sms_send") }.refused)
        assertEquals(all.map { it.at }.sortedDescending(), all.map { it.at })
    }

    @Test fun `a trade opened at night stands in the money list, once`() {
        val money = Ledger.money(all, day, zone)
        assertEquals(listOf("LINK aldı"), money.map { it.title })
        assertEquals("futures", money.single().opens)
        assertFalse(Ledger.rest(all, day, zone).any { it.money })
    }

    @Test fun `the bookkeeping of a permission is not a deed`() = assertTrue(all.none { it.title.startsWith("grant") })

    @Test fun `an undo belongs to one change only, and never to an earlier or refused one`() {
        assertEquals(listOf("gunkuran"), all.filter { it.undo != null }.map { it.who })
        val early = listOf(UndoEntry("u-2", "calendar_delete", "calendar_delete", at("06:29").toEpochMilli()))
        assertTrue(Ledger.of(parseWhatDidIActions(lines), early).all { it.undo == null })
        val two = undo + UndoEntry("u-3", "calendar_delete", "calendar_delete", at("06:30").toEpochMilli() + 950)
        assertEquals(1, Ledger.of(parseWhatDidIActions(lines), two).count { it.undo != null })
    }

    @Test fun `search reads every day and folds Turkish letters`() {
        val old = Ledger.of(parseWhatDidIActions(listOf("2026-11-02T08:00:00Z dsh session=s tool=budget_add ALLOW via=user detail=Kira ödendi")))
        val found = Ledger.find(all + old, "KIRA odendi", Locale.forLanguageTag("tr")) { it.title }
        assertEquals(listOf("Kira ödendi"), found.map { it.title })
        assertTrue(Ledger.find(all, "  ", Locale.ROOT) { it.title }.isEmpty())
    }

    @Test fun `in the morning the night is told, money first and at most three lines`() {
        val s = Story.of(all, ZonedDateTime.parse("2026-12-31T08:00:00+03:00[Europe/Istanbul]"))
        assertTrue(s.night)
        // The trade, the mail, the calendar, the budget and the job; not the look and not the refusal.
        assertEquals(5, s.done)
        assertEquals("LINK aldı", s.lines.first().title)
        assertEquals(3, s.lines.size)
    }

    @Test fun `after noon the day is told, and a day with nothing says nothing`() {
        val noon = ZonedDateTime.parse("2026-12-31T14:00:00+03:00[Europe/Istanbul]")
        assertFalse(Story.of(all, noon).night)
        val none = Story.of(emptyList(), noon)
        assertEquals(0, none.done)
        assertTrue(none.lines.isEmpty())
        assertEquals("work of tomorrow is not told today", 0, Story.of(all, noon.minusDays(2)).done)
    }

    @Test fun `nobody moves without work under way`() {
        assertTrue(awake(emptyList()).isEmpty())
        assertEquals(setOf("kayitci"), awake(listOf("mcp__phone__budget_add", "bash")))
        assertNull(all.first { it.title == "Sabah özeti" }.who)
    }
}
