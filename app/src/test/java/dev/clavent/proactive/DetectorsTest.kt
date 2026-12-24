package dev.clavent.proactive

import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Month
import dev.clavent.budget.PlanRow
import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class DetectorsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 11, 28)
    private val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val minute = 60_000L

    private fun n(
        key: String,
        pkg: String,
        title: String,
        text: String = "",
        minutesAgo: Long = 5,
    ) = NotificationEntry(key, pkg, title, text, noon - minutesAgo * minute)

    // unread

    @Test fun unread_after_three_hours_while_still_posted() {
        val c = Detectors.unread(listOf(n("a", "com.whatsapp", "Ali", "selam", minutesAgo = 181)), { true }, noon, today)
        assertEquals(1, c.size)
        assertEquals(Kinds.UNREAD, c.single().kind)
        assertEquals("Ali", c.single().subject)
        assertEquals("com.whatsapp", c.single().pkg)
    }

    @Test fun unread_not_before_three_hours() =
        assertTrue(Detectors.unread(listOf(n("a", "com.whatsapp", "Ali", minutesAgo = 179)), { true }, noon, today).isEmpty())

    @Test fun unread_gone_once_removed() =
        assertTrue(Detectors.unread(listOf(n("a", "com.whatsapp", "Ali", minutesAgo = 300)), { false }, noon, today).isEmpty())

    @Test fun unread_includes_instagram_and_groups_by_sender() {
        val c =
            Detectors.unread(
                listOf(
                    n("a", "com.instagram.android", "veli", "DM", minutesAgo = 200),
                    n("b", "com.instagram.android", "veli", "DM 2", minutesAgo = 190),
                    n("c", "com.example.game", "Oyun", "can doldu", minutesAgo = 400),
                ),
                { true },
                noon,
                today,
            )
        assertEquals(1, c.size)
        assertEquals("2", c.single().numbers[1])
    }

    // missed calls

    @Test fun missed_calls_one_card_per_caller_and_day() {
        val c =
            Detectors.missedCalls(
                listOf(n("a", "com.miui.voip", "Cevapsız arama", "Annem"), n("b", "com.miui.voip", "2 cevapsız arama", "Annem")),
                setOf("com.miui.voip"),
                today,
                zone,
            )
        assertEquals(1, c.size)
        assertEquals(Kinds.MISSED_CALL, c.single().kind)
        assertEquals("2", c.single().numbers[0])
    }

    // bills and campaigns

    @Test fun bill_and_campaign_candidates() {
        val c =
            Detectors.notificationCandidates(
                listOf(
                    n("a", "com.turktelekom", "Türk Telekom", "Faturanız 249,90 TL, son ödeme tarihi 05.12"),
                    n("b", "org.telegram.messenger", "Fırsat kanalı", "%40 kupon bu akşam bitiyor"),
                    n("c", "com.whatsapp", "Annem", "Akşama geliyor musun?"),
                ),
                since = noon - 60 * minute,
            )
        assertEquals(setOf(Kinds.BILL, Kinds.CAMPAIGN), c.map { it.kind }.toSet())
        assertTrue(c.all { (it.excerpt?.length ?: 0) <= Detectors.MAX_EXCERPT })
    }

    @Test fun old_notifications_are_not_candidates() =
        assertTrue(
            Detectors.notificationCandidates(listOf(n("a", "x", "Fatura", "Faturanız hazır", minutesAgo = 120)), since = noon - 60 * minute).isEmpty(),
        )

    // month saving

    private fun month(spent: Long) =
        Month(
            YearMonth.of(2026, 11),
            emptyList(),
            listOf(Entry(LocalDate.of(2026, 11, 5), spent, Kind.VARIABLE, "Market", "", "")),
            0,
        )

    /** The pool frees 17 000 this month; 5 000 already spent before today; saving share 3 000. */
    private val pool = dev.clavent.budget.testPool(spendable = 12_000, savingShare = 3_000)

    @Test fun month_saving_not_before_the_10th() = assertNull(Detectors.monthSaving(month(5_000), LocalDate.of(2026, 11, 9), null, pool))

    @Test fun month_saving_projects_the_month() {
        // spendable 17000 (12000 left + 5000 spent); 5000 in 10 days → 500/day × 30 = 15000; 17000 - 15000 + 3000 = 5000.
        val c = Detectors.monthSaving(month(5_000), LocalDate.of(2026, 11, 10), null, pool)
        assertNotNull(c)
        assertEquals(Kinds.MONTH_SAVING, c!!.kind)
        assertEquals(listOf(5_000L, 5_000L), c.amounts)
    }

    @Test fun month_saving_at_most_weekly() {
        val d = LocalDate.of(2026, 11, 20)
        assertNull(Detectors.monthSaving(month(5_000), d, d.minusDays(6), pool))
        assertNotNull(Detectors.monthSaving(month(5_000), d, d.minusDays(7), pool))
    }

    @Test fun month_saving_needs_a_known_pool() {
        assertNull(Detectors.monthSaving(month(5_000), LocalDate.of(2026, 11, 20), null, dev.clavent.budget.testPool(known = false)))
        assertNull(Detectors.monthSaving(month(5_000), LocalDate.of(2026, 11, 20), null, null))
    }

    // futures

    @Test fun real_balance_on_a_move_over_5_percent() {
        assertNull(Detectors.realBalance(null, 100.0, today))
        assertNull(Detectors.realBalance(104.0, null, today))
        assertNull(Detectors.realBalance(104.9, 100.0, today))
        val c = Detectors.realBalance(94.0, 100.0, today)
        assertNotNull(c)
        assertEquals(listOf("94.00", "-6.0"), c!!.numbers)
    }
}
