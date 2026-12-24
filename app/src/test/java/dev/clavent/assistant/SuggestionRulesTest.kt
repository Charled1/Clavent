package dev.clavent.assistant

import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SuggestionRulesTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val noon = LocalDateTime.of(2026, 11, 14, 12, 0)

    private fun notif(
        key: String,
        pkg: String,
        title: String,
        text: String = "",
        minutesAgo: Long = 5,
        now: LocalDateTime = noon,
    ) = NotificationEntry(key, pkg, title, text, now.minusMinutes(minutesAgo).atZone(zone).toInstant().toEpochMilli())

    private fun inputs(
        now: LocalDateTime = noon,
        notifications: List<NotificationEntry> = emptyList(),
        hasTodayNotes: Boolean = false,
        digestDoneToday: Boolean = false,
        automationCount: Int = 1,
    ) = RuleInputs(
        now,
        notifications,
        hasTodayNotes,
        digestDoneToday,
        automationCount,
        SuggestionRules.MESSAGING_PACKAGES,
        SuggestionRules.DIALER_PACKAGES,
        zone,
    )

    private fun kinds(i: RuleInputs) = SuggestionRules.evaluate(i).map { it.kind }

    @Test fun bill_keyword_turkish_folded() {
        val r = SuggestionRules.evaluate(inputs(notifications = listOf(notif("k1", "com.bank", "Son Ödeme Tarihi", "Elektrik"))))
        assertEquals(listOf(Suggestion.Rule("bill:com.bank:2026-11-14", SuggestionKind.BILL, "Son Ödeme Tarihi — Elektrik")), r)
    }

    @Test fun bill_keyword_in_text_and_english() {
        assertEquals(
            listOf(SuggestionKind.BILL),
            kinds(inputs(notifications = listOf(notif("k2", "x", "Hatırlatma", "Payment due tomorrow")))),
        )
        assertEquals(listOf(SuggestionKind.BILL), kinds(inputs(notifications = listOf(notif("k3", "x", "FATURANIZ HAZIR")))))
    }

    @Test fun three_messages_in_six_hours() {
        val three = (1..3).map { notif("m$it", "com.whatsapp", "Ali", "selam", minutesAgo = it * 30L) }
        val r = SuggestionRules.evaluate(inputs(notifications = three))
        assertEquals(listOf(Suggestion.Rule("messages:com.whatsapp:2026-11-14", SuggestionKind.MESSAGES, "com.whatsapp")), r)
        assertTrue(kinds(inputs(notifications = three.take(2))).isEmpty())
        val oneOld = three.take(2) + notif("m9", "com.whatsapp", "Ali", "eski", minutesAgo = 7 * 60)
        assertTrue(kinds(inputs(notifications = oneOld)).isEmpty())
    }

    @Test fun missed_call_from_dialer_only() {
        val r = SuggestionRules.evaluate(inputs(notifications = listOf(notif("c1", "com.miui.voip", "Cevapsız arama", "Annem"))))
        assertEquals(
            listOf(Suggestion.Rule("missed:${"Annem".hashCode()}:2026-11-14", SuggestionKind.MISSED_CALL, "Cevapsız arama — Annem")),
            r,
        )
        assertTrue(kinds(inputs(notifications = listOf(notif("c2", "com.whatsapp", "missed", "voice call")))).isEmpty())
    }

    @Test fun morning_window_edges() {
        fun at(
            h: Int,
            m: Int,
        ) = kinds(inputs(now = LocalDateTime.of(2026, 11, 14, h, m)))
        assertTrue(SuggestionKind.MORNING !in at(5, 59))
        assertTrue(SuggestionKind.MORNING in at(6, 0))
        assertTrue(SuggestionKind.MORNING in at(9, 59))
        assertTrue(SuggestionKind.MORNING !in at(10, 0))
        assertEquals("morning:2026-11-14", SuggestionRules.evaluate(inputs(now = LocalDateTime.of(2026, 11, 14, 7, 0))).single().id)
    }

    @Test fun day_summary_needs_notes_and_not_done() {
        val nine = LocalDateTime.of(2026, 11, 14, 21, 0)
        assertEquals(listOf(SuggestionKind.DAY_SUMMARY), kinds(inputs(now = nine, hasTodayNotes = true)))
        assertTrue(kinds(inputs(now = nine, hasTodayNotes = true, digestDoneToday = true)).isEmpty())
        assertTrue(kinds(inputs(now = nine, hasTodayNotes = false)).isEmpty())
        assertTrue(kinds(inputs(now = LocalDateTime.of(2026, 11, 14, 23, 0), hasTodayNotes = true)).isEmpty())
    }

    @Test fun first_automation_only_when_none() {
        assertEquals(
            listOf(Suggestion.Rule("automation:first", SuggestionKind.FIRST_AUTOMATION, null)),
            SuggestionRules.evaluate(inputs(automationCount = 0)),
        )
        assertTrue(kinds(inputs(automationCount = 2)).isEmpty())
    }

    @Test fun order_is_priority_order_evening() {
        val nine = LocalDateTime.of(2026, 11, 14, 21, 0)
        val n =
            listOf(
                notif("m1", "com.whatsapp", "A", now = nine),
                notif("m2", "com.whatsapp", "A", now = nine),
                notif("m3", "com.whatsapp", "A", now = nine),
                notif("c1", "com.android.phone", "Missed call", "Bob", now = nine),
                notif("b1", "com.bank", "Fatura", now = nine),
            )
        assertEquals(
            listOf(
                SuggestionKind.BILL,
                SuggestionKind.MISSED_CALL,
                SuggestionKind.MESSAGES,
                SuggestionKind.DAY_SUMMARY,
                SuggestionKind.FIRST_AUTOMATION,
            ),
            kinds(inputs(now = nine, notifications = n, hasTodayNotes = true, automationCount = 0)),
        )
    }

    @Test fun order_is_priority_order_morning() {
        val seven = LocalDateTime.of(2026, 11, 14, 7, 0)
        assertEquals(
            listOf(SuggestionKind.BILL, SuggestionKind.MORNING, SuggestionKind.FIRST_AUTOMATION),
            kinds(inputs(now = seven, notifications = listOf(notif("b1", "x", "bill ready", now = seven)), automationCount = 0)),
        )
    }

    private fun bills(vararg n: NotificationEntry) =
        SuggestionRules.evaluate(inputs(notifications = n.toList())).filter {
            it.kind == SuggestionKind.BILL
        }

    @Test fun bill_skips_payment_confirmations() =
        assertTrue(
            bills(
                notif("a", "com.akbank", "Akbank", "Ödemeniz alındı, teşekkürler"),
                notif("b", "com.garanti", "Garanti", "Kartınızla 120 TL harcama yapıldı, ödeme"),
                notif("c", "x", "X", "İade ödemesi hesabınıza geçti"),
            ).isEmpty(),
        )

    @Test fun bill_due_still_matches() =
        assertEquals(
            1,
            bills(notif("e", "com.enerjisa", "Enerjisa", "Son ödeme tarihi 20 Kasım, tutar 412 TL")).size,
        )

    @Test fun bill_one_per_app() =
        assertEquals(
            listOf("bill:com.turkcell:2026-11-14"),
            bills(
                notif("a", "com.turkcell", "Turkcell", "Faturanız hazır"),
                notif("b", "com.turkcell", "Turkcell", "Fatura hatırlatma", minutesAgo = 30),
            ).map {
                it.id
            },
        )

    @Test fun bill_subject_has_text() =
        assertEquals(
            "Enerjisa — Son ödeme tarihi 20 Kasım, tutar 412 TL",
            bills(notif("e", "com.enerjisa", "Enerjisa", "Son ödeme tarihi 20 Kasım, tutar 412 TL")).single().subject,
        )

    @Test fun missed_id_is_caller_and_day() {
        val r =
            SuggestionRules.evaluate(
                inputs(
                    notifications =
                        listOf(
                            notif("c1", "com.miui.voip", "Cevapsız arama", "Annem"),
                            notif("c2", "com.miui.voip", "2 cevapsız arama", "Annem", minutesAgo = 1),
                        ),
                ),
            )
        assertEquals(listOf("missed:${"Annem".hashCode()}:2026-11-14"), r.filter { it.kind == SuggestionKind.MISSED_CALL }.map { it.id })
    }

    @Test fun bill_skips_more_confirmations() =
        assertTrue(
            bills(
                notif("a", "a", "Banka", "Ödemeniz başarıyla alınmıştır"),
                notif("b", "b", "Enerjisa", "Fatura ödemeniz gerçekleşti"),
                notif("c", "c", "Turkcell", "Faturanız ödendi"),
                notif("d", "d", "Shop", "Payment successful"),
            ).isEmpty(),
        )

    @Test fun due_date_beats_paid_words() =
        assertEquals(1, bills(notif("e", "com.kart", "Kredi kartı", "Ekim dönemi harcamalarınız için son ödeme tarihi 20 Kasım")).size)

    @Test fun campaign_is_not_a_bill() {
        assertFalse(SuggestionRules.isBill("Telegram Kanal", "Ödeme fırsatı! %50 indirim kuponu"))
        assertFalse(SuggestionRules.isBill("Bilgi", "Ödeme alındı"))
        assertFalse(SuggestionRules.isBill("Shop", "Faturalı hatlara özel kampanya: %30 indirim"))
    }

    @Test fun operator_bill_with_due_date_is_a_bill() {
        assertTrue(SuggestionRules.isBill("Türk Telekom", "Faturanız 249,90 TL, son ödeme tarihi 05.12"))
        assertTrue(SuggestionRules.isBill("Fatura", "Kampanya: fatura ödemelerinde %10 iade, son ödeme 30.11"))
    }

    @Test fun campaign_words() {
        assertTrue(SuggestionRules.isCampaign("Trendyol", "%40 kupon bu akşam bitiyor"))
        assertTrue(SuggestionRules.isCampaign("Mağaza", "Büyük indirim başladı"))
        assertFalse(SuggestionRules.isCampaign("Annem", "Akşama geliyor musun?"))
    }
}
